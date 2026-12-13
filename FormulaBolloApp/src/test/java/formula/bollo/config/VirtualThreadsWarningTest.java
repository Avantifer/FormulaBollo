package formula.bollo.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

class VirtualThreadsWarningTest {
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "false", "true" })
    void avisaSinAbortarSoloSiElEntornoResueltoActivaHilosVirtuales(String enabled) {
        MockEnvironment environment = new MockEnvironment();
        if (enabled != null) environment.setProperty("spring.threads.virtual.enabled", enabled);
        Logger logger = (Logger) LoggerFactory.getLogger(VirtualThreadsWarning.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            new VirtualThreadsWarning(environment);

            if ("true".equals(enabled)) {
                assertThat(appender.list).hasSize(1);
                assertThat(appender.list.getFirst().getLevel()).isEqualTo(Level.ERROR);
                assertThat(appender.list.getFirst().getFormattedMessage())
                        .contains("spring.threads.virtual.enabled", "Java 21");
            } else {
                assertThat(appender.list).isEmpty();
            }
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
