package formula.bollo.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.time.Clock;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import formula.bollo.config.WebSocketConfig.CacheWebSocketHandler;
import formula.bollo.service.CacheService;

@Isolated
class WebSocketSendLoggingTest {
    @Test
    void disconnectedClientIsLoggedAtDebugAndRemoved() throws Exception {
        assertFailureLogging(new IOException("Disconnected"), null);
    }

    @Test
    void unexpectedSendFailureIsLoggedAtErrorAndRemoved() throws Exception {
        assertFailureLogging(new IllegalStateException("Unexpected send failure"), null);
    }

    @Test
    void disconnectedClientCloseFailureIsAlsoLoggedAtDebug() throws Exception {
        assertFailureLogging(new IOException("Disconnected"), new IOException("Already disconnected"));
    }

    @Test
    void unexpectedCloseFailureIsStillLoggedAtError() throws Exception {
        assertFailureLogging(new IOException("Disconnected"), new IllegalStateException("Unexpected close failure"));
    }

    private void assertFailureLogging(Exception sendFailure, Exception closeFailure) throws Exception {
        var cache = mock(CacheService.class);
        when(cache.getCurrentVersion()).thenReturn(1, 2);
        var handler = new CacheWebSocketHandler(cache, Runnable::run, Clock.systemUTC(), 20);
        var session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("broken");
        when(session.isOpen()).thenReturn(true);
        doThrow(sendFailure).when(session).sendMessage(any());
        if (closeFailure != null) doThrow(closeFailure).when(session).close(any());

        Logger logger = (Logger) LoggerFactory.getLogger(WebSocketConfig.class);
        Level previous = logger.getLevel();
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        logger.setLevel(Level.DEBUG);
        try {
            handler.afterConnectionEstablished(session);
            handler.checkAndNotify();
            verify(session, times(1)).sendMessage(any());
            verify(session, times(1)).close(CloseStatus.SERVER_ERROR);
            assertAll(
                    () -> assertLoggedAt(events, sendFailure,
                            sendFailure instanceof IOException ? Level.DEBUG : Level.ERROR),
                    () -> {
                        if (closeFailure != null) assertLoggedAt(events, closeFailure,
                                closeFailure instanceof IOException ? Level.DEBUG : Level.ERROR);
                    },
                    () -> assertEquals((sendFailure instanceof RuntimeException ? 1 : 0)
                                    + (closeFailure instanceof RuntimeException ? 1 : 0),
                            events.list.stream().filter(event -> event.getLevel() == Level.ERROR).count(),
                            "Only unexpected runtime failures should produce ERROR logs"));
        } finally {
            logger.setLevel(previous);
            logger.detachAppender(events);
            events.stop();
        }
    }

    private void assertLoggedAt(ListAppender<ILoggingEvent> events, Exception failure, Level expected) {
        var event = events.list.stream().filter(entry -> entry.getThrowableProxy() != null
                && failure.getMessage().equals(entry.getThrowableProxy().getMessage())).findFirst().orElseThrow();
        assertEquals(expected, event.getLevel(), failure.getMessage());
    }
}
