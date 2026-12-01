package formula.bollo.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import formula.bollo.config.WebSocketConfig.CacheWebSocketHandler;
import formula.bollo.service.CacheService;

class SlowCacheBroadcastTest {
    @Test
    void slowBroadcastDoesNotDelayOtherClientsOrPublisher() throws Exception {
        var cache = mock(CacheService.class);
        var version = new AtomicInteger(1);
        when(cache.getCurrentVersion()).thenAnswer(invocation -> version.get());
        var handler = new CacheWebSocketHandler(cache);
        var slow = session("Luma-client");
        var fast = session("Neri-client");
        var slowEntered = new CountDownLatch(1);
        var releaseSlow = new CountDownLatch(1);
        var fastReceived = new CountDownLatch(1);
        var publisherReturned = new CountDownLatch(1);
        doAnswer(invocation -> {
            TextMessage message = invocation.getArgument(0);
            if (message.getPayload().equals("2")) {
                slowEntered.countDown();
                assertTrue(releaseSlow.await(5, TimeUnit.SECONDS), "Slow client was not released");
            }
            return null;
        }).when(slow).sendMessage(any());
        doAnswer(invocation -> {
            TextMessage message = invocation.getArgument(0);
            if (message.getPayload().equals("2")) fastReceived.countDown();
            return null;
        }).when(fast).sendMessage(any());
        handler.afterConnectionEstablished(slow);
        handler.afterConnectionEstablished(fast);
        version.set(2);
        boolean deliveredWhileBlocked;
        boolean returnedWhileBlocked;
        try (var executor = Executors.newSingleThreadExecutor()) {
            var broadcast = executor.submit(() -> {
                handler.checkAndNotify();
                publisherReturned.countDown();
            });
            try {
                assertTrue(slowEntered.await(5, TimeUnit.SECONDS), "Broadcast did not reach slow client");
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
                deliveredWhileBlocked = fastReceived.await(1, TimeUnit.SECONDS);
                returnedWhileBlocked = publisherReturned.await(
                        Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            } finally {
                releaseSlow.countDown();
            }
            broadcast.get(5, TimeUnit.SECONDS);
        }
        // Both must hold regardless of which client the session map visits first.
        assertAll(
                () -> assertTrue(deliveredWhileBlocked, "Client B must receive version 2 within 1s while client A is blocked"),
                () -> assertTrue(returnedWhileBlocked, "checkAndNotify must return within 1s while client A is blocked"));
    }

    private WebSocketSession session(String id) {
        var session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.isOpen()).thenReturn(true);
        return session;
    }
}
