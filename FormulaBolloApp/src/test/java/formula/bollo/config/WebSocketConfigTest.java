package formula.bollo.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.PongMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.ServletWebSocketHandlerRegistry;
import org.springframework.web.socket.server.support.OriginHandshakeInterceptor;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;

import formula.bollo.config.WebSocketConfig.CacheWebSocketHandler;
import formula.bollo.service.CacheService;

class WebSocketConfigTest {
    private final CacheService cache = mock(CacheService.class);

    private WebSocketSession session(String id) {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.isOpen()).thenReturn(true);
        when(session.getRemoteAddress()).thenReturn(null);
        return session;
    }

    @Test
    void textMessagesAreIgnored() throws Exception {
        when(cache.getCurrentVersion()).thenReturn(1);
        var handler = new CacheWebSocketHandler(cache, Runnable::run, Clock.systemUTC(), 20);
        var session = session("client");
        handler.afterConnectionEstablished(session);
        clearInvocations(session);
        handler.handleMessage(session, new TextMessage("client-input"));
        verify(session, never()).sendMessage(any());
    }

    @Test
    void rejectsThe501stSessionAndFreesClosedSlots() throws Exception {
        when(cache.getCurrentVersion()).thenReturn(1);
        var handler = new CacheWebSocketHandler(cache, Runnable::run, Clock.systemUTC(), 20);
        var first = session("0");
        handler.afterConnectionEstablished(first);
        verify(first).sendMessage(new TextMessage("1"));
        for (int i = 1; i < 500; i++) {
            var accepted = session("" + i);
            handler.afterConnectionEstablished(accepted);
            verify(accepted).sendMessage(new TextMessage("1"));
            verify(accepted, never()).close(any());
        }
        var excess = session("excess");
        handler.afterConnectionEstablished(excess);
        verify(excess).close(CloseStatus.SERVICE_OVERLOAD);
        verify(excess, never()).sendMessage(any());
        handler.afterConnectionClosed(first, CloseStatus.NORMAL);
        var replacement = session("replacement");
        handler.afterConnectionEstablished(replacement);
        verify(replacement).sendMessage(new TextMessage("1"));
        verify(replacement, never()).close(any());
    }

    @Test
    void initialAndBroadcastMessagesNeverWriteToTheSessionConcurrently() throws Exception {
        AtomicInteger version = new AtomicInteger(1);
        when(cache.getCurrentVersion()).thenAnswer(i -> version.get());
        var handler = new CacheWebSocketHandler(cache, Runnable::run, Clock.systemUTC(), 20);
        var session = session("slow");
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var writing = new AtomicBoolean();
        List<String> received = new java.util.concurrent.CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
            assertTrue(writing.compareAndSet(false, true), "Concurrent session write");
            try {
                TextMessage message = invocation.getArgument(0);
                if (message.getPayload().equals("1")) {
                    entered.countDown();
                    assertTrue(release.await(5, TimeUnit.SECONDS));
                }
                received.add(message.getPayload());
            } finally { writing.set(false); }
            return null;
        }).when(session).sendMessage(any());
        try (var executor = Executors.newFixedThreadPool(2)) {
            var initial = executor.submit(() -> { handler.afterConnectionEstablished(session); return null; });
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                version.set(2);
                var broadcast = executor.submit(handler::checkAndNotify);
                broadcast.get(5, TimeUnit.SECONDS);
            } finally { release.countDown(); }
            initial.get(5, TimeUnit.SECONDS);
        }
        assertEquals(List.of("1", "2"), received);
    }

    @Test
    void concurrentChecksBroadcastEachVersionOnlyOnce() throws Exception {
        AtomicInteger version = new AtomicInteger(1);
        when(cache.getCurrentVersion()).thenAnswer(i -> version.get());
        var handler = new CacheWebSocketHandler(cache, Runnable::run, Clock.systemUTC(), 20);
        var session = session("client");
        handler.afterConnectionEstablished(session);
        version.set(2);
        try (var executor = Executors.newFixedThreadPool(8)) {
            var start = new CountDownLatch(1);
            var tasks = new ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 16; i++) tasks.add(executor.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                handler.checkAndNotify();
                return null;
            }));
            start.countDown();
            for (var task : tasks) task.get(5, TimeUnit.SECONDS);
        }
        verify(session, times(1)).sendMessage(new TextMessage("2"));
    }

    @Test
    void blockedVersionReadDoesNotBlockConnectionsPongsOrSending() throws Exception {
        var reading = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        when(cache.getCurrentVersion()).thenAnswer(invocation -> {
            if (calls.incrementAndGet() == 1) return 1;
            reading.countDown();
            release.await();
            return 2;
        });
        var handler = new CacheWebSocketHandler(cache, Runnable::run, Clock.systemUTC(), 20);
        var existing = session("existing");
        handler.afterConnectionEstablished(existing);
        var newcomer = session("newcomer");
        try (var executor = Executors.newFixedThreadPool(3)) {
            var check = executor.submit(handler::checkAndNotify);
            try {
                assertTrue(reading.await(5, TimeUnit.SECONDS));
                var connection = executor.submit(() -> {
                    handler.afterConnectionEstablished(newcomer);
                    return null;
                });
                var pong = executor.submit(() -> {
                    handler.handleMessage(existing, new PongMessage());
                    return null;
                });
                assertAll(
                        () -> connection.get(5, TimeUnit.SECONDS),
                        () -> pong.get(5, TimeUnit.SECONDS),
                        () -> verify(newcomer).sendMessage(new TextMessage("1")));
            } finally {
                release.countDown();
            }
            check.get(5, TimeUnit.SECONDS);
        }
        verify(existing).sendMessage(new TextMessage("2"));
        verify(newcomer).sendMessage(new TextMessage("2"));
    }

    @Test
    void olderVersionReadCannotBeAppliedAfterANewerCheck() throws Exception {
        var reading = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        when(cache.getCurrentVersion()).thenAnswer(invocation -> {
            int call = calls.incrementAndGet();
            if (call == 1) return 1;
            if (call == 2) {
                reading.countDown();
                release.await();
                return 2;
            }
            return 3;
        });
        var handler = new CacheWebSocketHandler(cache, Runnable::run, Clock.systemUTC(), 20);
        var client = session("client");
        List<String> received = new java.util.concurrent.CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
            received.add(((TextMessage) invocation.getArgument(0)).getPayload());
            return null;
        }).when(client).sendMessage(any());
        handler.afterConnectionEstablished(client);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(handler::checkAndNotify);
            try {
                assertTrue(reading.await(5, TimeUnit.SECONDS));
                var started = new CountDownLatch(1);
                var secondThread = new java.util.concurrent.atomic.AtomicReference<Thread>();
                var second = executor.submit(() -> {
                    secondThread.set(Thread.currentThread());
                    started.countDown();
                    handler.checkAndNotify();
                });
                try {
                    assertTrue(started.await(5, TimeUnit.SECONDS));
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    while (!second.isDone() && secondThread.get().getState() != Thread.State.WAITING
                            && secondThread.get().getState() != Thread.State.BLOCKED) {
                        assertTrue(System.nanoTime() < deadline, "Second check neither completed nor waited");
                        Thread.onSpinWait();
                    }
                } finally {
                    release.countDown();
                }
                first.get(5, TimeUnit.SECONDS);
                second.get(5, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
        }
        assertEquals("3", received.getLast(), received.toString());
        assertFalse(received.subList(received.indexOf("3") + 1, received.size()).contains("2"),
                received.toString());
    }

    @Test
    void restoredDatabaseWithALowerVersionIsAlsoBroadcast() throws Exception {
        when(cache.getCurrentVersion()).thenReturn(3, 2);
        var handler = new CacheWebSocketHandler(cache, Runnable::run, Clock.systemUTC(), 20);
        var client = session("client");
        handler.afterConnectionEstablished(client);
        handler.checkAndNotify();
        var order = inOrder(client);
        order.verify(client).sendMessage(new TextMessage("3"));
        order.verify(client).sendMessage(new TextMessage("2"));
    }

    @Test
    void rapidPublicationsQueueOnlyOneSenderAndEndWithTheLatestVersion() throws Exception {
        var version = new AtomicInteger(1);
        when(cache.getCurrentVersion()).thenAnswer(invocation -> version.get());
        var tasks = new ArrayDeque<Runnable>();
        var handler = new CacheWebSocketHandler(cache, tasks::add, Clock.systemUTC(), 20);
        var session = session("Luma");
        handler.afterConnectionEstablished(session);
        tasks.remove().run();
        for (int i = 2; i <= 100; i++) {
            version.set(i);
            handler.checkAndNotify();
        }
        assertEquals(1, tasks.size());
        tasks.remove().run();
        handler.checkAndNotify();
        assertTrue(tasks.isEmpty());
        var order = inOrder(session);
        order.verify(session).sendMessage(new TextMessage("1"));
        order.verify(session).sendMessage(new TextMessage("100"));
        verify(session, times(2)).sendMessage(any());
    }

    @Test
    void pingAndPublicationDuringADataWriteUseTheSameSender() throws Exception {
        var version = new AtomicInteger(1);
        when(cache.getCurrentVersion()).thenAnswer(invocation -> version.get());
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var writing = new AtomicBoolean();
        List<Object> received = new java.util.concurrent.CopyOnWriteArrayList<>();
        var session = session("Luma");
        doAnswer(invocation -> {
            assertTrue(writing.compareAndSet(false, true), "Concurrent ping/data write");
            try {
                Object message = invocation.getArgument(0);
                if (message.equals(new TextMessage("1"))) {
                    entered.countDown();
                    assertTrue(release.await(5, TimeUnit.SECONDS));
                }
                received.add(message);
            } finally { writing.set(false); }
            return null;
        }).when(session).sendMessage(any());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var handler = new CacheWebSocketHandler(cache, executor, Clock.systemUTC(), 20);
            try {
                handler.afterConnectionEstablished(session);
                assertTrue(entered.await(1, TimeUnit.SECONDS));
                handler.pingAndCheckSessions();
                version.set(2);
                handler.checkAndNotify();
            } finally { release.countDown(); }
        }
        assertEquals(List.of(new TextMessage("1"), new PingMessage(), new TextMessage("2")), received);
    }

    @Test
    void failedSendRemovesAndClosesTheSession() throws Exception {
        when(cache.getCurrentVersion()).thenReturn(1);
        var handler = new CacheWebSocketHandler(cache, Runnable::run, Clock.systemUTC(), 20);
        var failed = session("Luma");
        doThrow(new java.io.IOException("Fallo simulado")).when(failed).sendMessage(any());
        handler.afterConnectionEstablished(failed);
        verify(failed).close(CloseStatus.SERVER_ERROR);
        when(cache.getCurrentVersion()).thenReturn(2);
        handler.checkAndNotify();
        verify(failed, times(1)).sendMessage(any());
        verify(failed, times(1)).close(any());
    }

    @Test
    void defaultHandshakeAcceptsOnlyTheProductionFrontend() throws Exception {
        var registry = new ServletWebSocketHandlerRegistry();
        when(cache.getCurrentVersion()).thenReturn(1);
        new WebSocketConfig(new CacheWebSocketHandler(cache, Runnable::run, Clock.systemUTC(), 20))
                .registerWebSocketHandlers(registry);
        // Use the actual registered handshake, so Spring's origin normalization is exercised.
        var mapping = registry.getHandlerMapping();
        mapping.setPatternParser(null);
        // Sin contexto el mapeo no registra las URLs y getHandler devuelve null.
        mapping.setApplicationContext(new org.springframework.context.support.StaticApplicationContext());
        for (String origin : List.of("https://formulabollo.es", "http://localhost:4200", "https://evil.example")) {
            var request = new MockHttpServletRequest("GET", "/ws/cache-version");
            request.addHeader("Origin", origin);
            var chain = mapping.getHandler(request);
            var httpHandler = (org.springframework.web.socket.server.support.WebSocketHttpRequestHandler) chain.getHandler();
            var interceptor = (OriginHandshakeInterceptor) httpHandler.getHandshakeInterceptors().stream()
                    .filter(OriginHandshakeInterceptor.class::isInstance).findFirst().orElseThrow();
            assertEquals(origin.equals("https://formulabollo.es"), interceptor.beforeHandshake(
                    new ServletServerHttpRequest(request), new ServletServerHttpResponse(new MockHttpServletResponse()),
                    httpHandler.getWebSocketHandler(), new java.util.HashMap<>()));
        }
    }
}
