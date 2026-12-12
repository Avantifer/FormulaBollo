package formula.bollo.config;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.locks.ReentrantLock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.PongMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import formula.bollo.service.CacheService;
import formula.bollo.utils.Constants;
import lombok.extern.log4j.Log4j2;

import org.jspecify.annotations.NonNull;

@Configuration
@Log4j2
@EnableWebSocket
@EnableScheduling
public class WebSocketConfig implements WebSocketConfigurer {

  private final CacheWebSocketHandler handler;
  @Value("${app.allowed-origins:" + Constants.PRODUCTION_FRONTEND + "}")
  private String allowedOrigins = Constants.PRODUCTION_FRONTEND;

  public WebSocketConfig(CacheWebSocketHandler handler) {
    this.handler = handler;
  }

  @Bean
  static CacheWebSocketHandler cacheWebSocketHandler(CacheService cacheService,
      Clock clock, @Value("${websocket.max-sessions-per-ip:20}") int maxSessionsPerIp) {
    return new CacheWebSocketHandler(cacheService, Thread::startVirtualThread, clock, maxSessionsPerIp);
  }

  @Override
  public void registerWebSocketHandlers(@NonNull WebSocketHandlerRegistry registry) {
    registry.addHandler(handler, "/ws/cache-version")
      .setAllowedOrigins(CorsConfig.parseAllowedOrigins(allowedOrigins).toArray(String[]::new));
  }

  public static class CacheWebSocketHandler extends TextWebSocketHandler {
    private final CacheService cacheService;
    private final Executor executor;
    private final Clock clock;
    private final int maxSessionsPerIp;
    private static final int MAX_SESSIONS = 500;
    private static final int SEND_TIME_LIMIT_MS = 10_000;
    private static final int BUFFER_SIZE_LIMIT_BYTES = 64 * 1024;
    private static final int PONG_TIMEOUT_MS = 90_000;
    private Integer currentVersion;
    private final Map<String, ClientSession> sessions = new ConcurrentHashMap<>();
    private final ReentrantLock checkLock = new ReentrantLock();
    private final ReentrantLock notificationLock = new ReentrantLock();

    public CacheWebSocketHandler(CacheService cacheService) {
      this(cacheService, Thread::startVirtualThread, Clock.systemUTC(), 20);
    }

    public CacheWebSocketHandler(CacheService cacheService, Executor executor, Clock clock, int maxSessionsPerIp) {
      if (maxSessionsPerIp < 1) throw new IllegalArgumentException("El límite de sesiones por IP debe ser positivo");
      this.cacheService = cacheService;
      this.executor = executor;
      this.clock = clock;
      this.maxSessionsPerIp = maxSessionsPerIp;
      this.currentVersion = cacheService.getCurrentVersion();
    }

    @Override
    public void afterConnectionEstablished(@NonNull WebSocketSession session) throws Exception {
      ClientSession client = new ClientSession(session, clock.millis());
      boolean accepted;
      notificationLock.lock();
      try {
        sessions.values().removeIf(existing -> !existing.session.isOpen());
        accepted = sessions.size() < MAX_SESSIONS && (client.ip == null || sessions.values().stream()
            .filter(existing -> client.ip.equals(existing.ip)).count() < maxSessionsPerIp);
        if (accepted) {
          client.latestVersion = currentVersion;
          client.running = true;
          sessions.put(session.getId(), client);
        }
      } finally {
        notificationLock.unlock();
      }
      if (!accepted) {
        session.close(CloseStatus.SERVICE_OVERLOAD);
        return;
      }
      executor.execute(() -> drain(client));
    }

    @Override
    public void afterConnectionClosed(@NonNull WebSocketSession session, @NonNull CloseStatus status) {
      sessions.remove(session.getId());
    }

    @Override
    public void handleTransportError(@NonNull WebSocketSession session, @NonNull Throwable exception) {
      ClientSession client = sessions.remove(session.getId());
      if (client != null) executor.execute(() -> close(client, CloseStatus.SERVER_ERROR));
      if (exception instanceof IOException) {
        if (client != null) log.debug("Cliente desconectado de la sesión WebSocket");
      } else {
        log.error("Error de transporte en la sesión", exception);
      }
    }

    @Override
    protected void handlePongMessage(@NonNull WebSocketSession session, @NonNull PongMessage message) {
      notificationLock.lock();
      try {
        ClientSession client = sessions.get(session.getId());
        if (client != null) client.lastPong = clock.millis();
      } finally {
        notificationLock.unlock();
      }
    }

    public void checkAndNotify() {
      List<ClientSession> ready = new ArrayList<>();
      checkLock.lock();
      try {
        Integer newVersion = cacheService.getCurrentVersion();
        notificationLock.lock();
        try {
          sessions.values().removeIf(client -> !client.session.isOpen());
          if (!newVersion.equals(currentVersion)) {
            currentVersion = newVersion;
            sessions.values().forEach(client -> {
              client.latestVersion = newVersion;
              prepareSender(client, ready);
            });
          }
        } finally {
          notificationLock.unlock();
        }
      } finally {
        checkLock.unlock();
      }
      ready.forEach(client -> executor.execute(() -> drain(client)));
    }

    @Scheduled(fixedRate = 30_000, initialDelay = 30_000)
    public void pingAndCheckSessions() {
      List<ClientSession> ready = new ArrayList<>();
      List<ClientSession> expired = new ArrayList<>();
      notificationLock.lock();
      try {
        long now = clock.millis();
        sessions.values().removeIf(client -> {
          if (!client.session.isOpen()) return true;
          // El decorador no detecta por sí solo un envío atascado si no llega otro envío.
          if (now - client.lastPong >= PONG_TIMEOUT_MS
              || (client.inFlight && now - client.sendStarted >= SEND_TIME_LIMIT_MS)) {
            expired.add(client);
            return true;
          }
          client.pendingPing = true;
          prepareSender(client, ready);
          return false;
        });
      } finally {
        notificationLock.unlock();
      }
      expired.forEach(client -> executor.execute(() -> close(client, CloseStatus.SESSION_NOT_RELIABLE)));
      ready.forEach(client -> executor.execute(() -> drain(client)));
    }

    private void prepareSender(ClientSession client, List<ClientSession> ready) {
      if (!client.running) {
        client.running = true;
        ready.add(client);
      }
    }

    private void drain(ClientSession client) {
      while (true) {
        WebSocketMessage<?> message;
        Integer version = null;
        notificationLock.lock();
        try {
          if (sessions.get(client.session.getId()) != client) return;
          if (client.pendingPing) {
            message = new PingMessage();
            client.pendingPing = false;
          } else if (!client.latestVersion.equals(client.lastSentVersion)) {
            version = client.latestVersion;
            message = new TextMessage(version.toString());
          } else {
            // Soltar y volver a comprobar son atómicos respecto a nuevos avisos y pings.
            client.running = false;
            return;
          }
          client.inFlight = true;
          client.sendStarted = clock.millis();
        } finally {
          notificationLock.unlock();
        }
        try {
          client.session.sendMessage(message);
        } catch (IOException | RuntimeException e) {
          if (sessions.remove(client.session.getId(), client)) close(client, CloseStatus.SERVER_ERROR);
          if (e instanceof IOException) {
            log.debug("Error al notificar a la sesión", e);
          } else {
            log.error("Error al notificar a la sesión", e);
          }
          return;
        }
        notificationLock.lock();
        try {
          client.inFlight = false;
          if (version != null) client.lastSentVersion = version;
        } finally {
          notificationLock.unlock();
        }
      }
    }

    private void close(ClientSession client, CloseStatus status) {
      try {
        client.session.close(status);
      } catch (IOException | RuntimeException e) {
        if (e instanceof IOException) {
          log.debug("Error al cerrar sesión", e);
        } else {
          log.error("Error al cerrar sesión", e);
        }
      }
    }

    private static class ClientSession {
      private final ConcurrentWebSocketSessionDecorator session;
      private final String ip;
      private Integer latestVersion;
      private Integer lastSentVersion;
      private boolean running;
      private boolean pendingPing;
      private boolean inFlight;
      private long sendStarted;
      private long lastPong;

      private ClientSession(WebSocketSession session, long now) {
        this.session = new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, BUFFER_SIZE_LIMIT_BYTES);
        InetSocketAddress address = session.getRemoteAddress();
        this.ip = address == null ? null : address.getAddress() == null
            ? address.getHostString() : address.getAddress().getHostAddress();
        this.lastPong = now;
      }
    }
  }
}
