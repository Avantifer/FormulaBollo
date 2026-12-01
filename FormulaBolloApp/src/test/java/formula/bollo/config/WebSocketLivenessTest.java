package formula.bollo.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.PongMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import formula.bollo.config.WebSocketConfig.CacheWebSocketHandler;
import formula.bollo.service.CacheService;

class WebSocketLivenessTest {
    @Test
    void defaultIpCapRejectsThe21stConnectionAndClosedSessionsFreeTheirSlot() throws Exception {
        var cache = mock(CacheService.class);
        when(cache.getCurrentVersion()).thenReturn(1);
        var handler = new CacheWebSocketHandler(cache, Runnable::run, Clock.systemUTC(), 20);
        var first = session("Luma-0", "192.0.2.1");
        handler.afterConnectionEstablished(first);
        verify(first).sendMessage(new TextMessage("1"));
        verify(first, never()).close(any());
        for (int i = 1; i < 20; i++) {
            var accepted = session("Luma-" + i, "192.0.2.1");
            handler.afterConnectionEstablished(accepted);
            verify(accepted).sendMessage(new TextMessage("1"));
            verify(accepted, never()).close(any());
        }
        var excess = session("Neri-excess", "192.0.2.1");
        handler.afterConnectionEstablished(excess);
        verify(excess).close(CloseStatus.SERVICE_OVERLOAD);
        verify(excess, never()).sendMessage(any());

        var otherIp = session("Vela", "192.0.2.2");
        handler.afterConnectionEstablished(otherIp);
        verify(otherIp).sendMessage(new TextMessage("1"));
        handler.afterConnectionClosed(first, CloseStatus.NORMAL);
        var replacement = session("Luma-new", "192.0.2.1");
        handler.afterConnectionEstablished(replacement);
        verify(replacement).sendMessage(new TextMessage("1"));
        verify(replacement, never()).close(any());
    }

    @Test
    void ipCapIsOverridableByProperty() {
        var cache = mock(CacheService.class);
        when(cache.getCurrentVersion()).thenReturn(1);
        new ApplicationContextRunner().withUserConfiguration(WebSocketConfig.class)
                .withBean(CacheService.class, () -> cache)
                .withBean(Clock.class, Clock::systemUTC)
                .withPropertyValues("websocket.max-sessions-per-ip=2")
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    var handler = context.getBean(CacheWebSocketHandler.class);
                    var first = session("Luma", "192.0.2.1");
                    var second = session("Neri", "192.0.2.1");
                    handler.afterConnectionEstablished(first);
                    handler.afterConnectionEstablished(second);
                    verify(first, timeout(1000)).sendMessage(new TextMessage("1"));
                    verify(second, timeout(1000)).sendMessage(new TextMessage("1"));
                    verify(first, never()).close(any());
                    verify(second, never()).close(any());
                    var excess = session("Vela", "192.0.2.1");
                    handler.afterConnectionEstablished(excess);
                    verify(excess).close(CloseStatus.SERVICE_OVERLOAD);
                    verify(excess, never()).sendMessage(any());
                });
    }

    @Test
    void pingsAndPongsKeepActiveSessionsAliveAndExpireSilentOnesAt90Seconds() throws Exception {
        var cache = mock(CacheService.class);
        when(cache.getCurrentVersion()).thenReturn(1);
        var clock = new TestClock();
        var handler = new CacheWebSocketHandler(cache, Runnable::run, clock, 20);
        var active = session("Luma", null);
        var silent = session("Neri", null);
        handler.afterConnectionEstablished(active);
        handler.afterConnectionEstablished(silent);
        clock.advance(30);
        handler.pingAndCheckSessions();
        verify(active).sendMessage(any(PingMessage.class));
        verify(silent).sendMessage(any(PingMessage.class));
        clock.advance(30);
        handler.handleMessage(active, new PongMessage());
        clock.advance(29);
        handler.pingAndCheckSessions();
        verify(silent, never()).close(any());
        clock.advance(1);
        handler.pingAndCheckSessions();
        verify(silent).close(any());
        verify(active, never()).close(any());
        clock.advance(60);
        handler.pingAndCheckSessions();
        verify(active).close(any());
        handler.pingAndCheckSessions();
        verify(active, times(1)).close(any());
        verify(silent, times(1)).close(any());
    }

    @Test
    void blockedPingAndCloseDoNotDelayOtherPingsOrSchedulerAndFreeTheIpSlot() throws Exception {
        var cache = mock(CacheService.class);
        when(cache.getCurrentVersion()).thenReturn(1);
        var clock = new TestClock();
        var pingEntered = new CountDownLatch(1);
        var closeEntered = new CountDownLatch(1);
        var releasePing = new CountDownLatch(1);
        var releaseClose = new CountDownLatch(1);
        var writing = new AtomicBoolean();
        var slow = session("Luma", "192.0.2.1");
        var fast = session("Neri", "192.0.2.2");
        doAnswer(invocation -> {
            assertTrue(writing.compareAndSet(false, true), "Concurrent ping/data write");
            try {
                if (invocation.getArgument(0) instanceof PingMessage) {
                    pingEntered.countDown();
                    assertTrue(releasePing.await(5, TimeUnit.SECONDS));
                }
            } finally { writing.set(false); }
            return null;
        }).when(slow).sendMessage(any());
        doAnswer(invocation -> {
            closeEntered.countDown();
            assertTrue(releaseClose.await(5, TimeUnit.SECONDS));
            return null;
        }).when(slow).close(any());
        try (var senders = Executors.newVirtualThreadPerTaskExecutor();
                var scheduler = Executors.newSingleThreadExecutor()) {
            var asynchronous = new AtomicBoolean();
            var completed = new LinkedBlockingQueue<Boolean>();
            var handler = new CacheWebSocketHandler(cache, task -> {
                if (!asynchronous.get()) task.run();
                else senders.execute(() -> {
                    task.run();
                    completed.add(true);
                });
            }, clock, 1);
            try {
                handler.afterConnectionEstablished(slow);
                handler.afterConnectionEstablished(fast);
                asynchronous.set(true);
                clock.advance(30);
                scheduler.submit(handler::pingAndCheckSessions).get(1, TimeUnit.SECONDS);
                assertTrue(pingEntered.await(1, TimeUnit.SECONDS));
                assertEquals(Boolean.TRUE, completed.poll(1, TimeUnit.SECONDS));
                verify(fast, timeout(1000)).sendMessage(any(PingMessage.class));
                handler.checkAndNotify();
                clock.advance(30);
                scheduler.submit(handler::pingAndCheckSessions).get(1, TimeUnit.SECONDS);
                assertTrue(closeEntered.await(1, TimeUnit.SECONDS), "Stuck send must be closed without another write");
                verify(fast, timeout(1000).times(2)).sendMessage(any(PingMessage.class));
                var replacement = session("Vela", "192.0.2.1");
                handler.afterConnectionEstablished(replacement);
                verify(replacement, timeout(1000)).sendMessage(new TextMessage("1"));
                verify(replacement, never()).close(any());
            } finally {
                releasePing.countDown();
                releaseClose.countDown();
            }
        }
    }

    private static class TestClock extends Clock {
        private volatile Instant now = Instant.parse("2026-01-01T00:00:00Z");
        void advance(long seconds) { now = now.plusSeconds(seconds); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private WebSocketSession session(String id, String ip) {
        var session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.isOpen()).thenReturn(true);
        if (ip != null) when(session.getRemoteAddress()).thenReturn(new InetSocketAddress(ip, 12345));
        return session;
    }
}
