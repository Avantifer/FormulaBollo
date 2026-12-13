package formula.bollo.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.logging.LoggingInitializationContext;
import org.springframework.boot.logging.logback.LogbackLoggingSystem;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.AsyncAppender;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.ConsoleAppender;
import ch.qos.logback.core.FileAppender;
import ch.qos.logback.core.status.Status;

class ProductionConfigTest {
    private static final Path RESOURCES = Path.of("src/main/resources");
    @TempDir Path logs;

    @Test
    void shippedPropertiesDisableVirtualThreadsToAvoidJava21CacheSyncDeadlocks() throws Exception {
        try (var files = Files.newDirectoryStream(RESOURCES, "application*.properties")) {
            for (Path file : files) {
                Properties properties = new Properties();
                try (var input = Files.newInputStream(file)) {
                    properties.load(input);
                }
                assertThat(Boolean.parseBoolean(properties.getProperty("spring.threads.virtual.enabled", "false").trim()))
                        .as("%s: spring.threads.virtual.enabled", file.getFileName()).isFalse();
            }
        }
    }

    @Test
    void proProfileRootUsesOnlyFileAppenders() throws Exception {
        LoggerContext context = configuredLogging("pro");
        try {
            assertThat(rootAppenders(context)).isNotEmpty();
            for (var appender : rootAppenders(context)) {
                if (appender instanceof AsyncAppender async) {
                    var children = new ArrayList<Appender<ILoggingEvent>>();
                    async.iteratorForAppenders().forEachRemaining(children::add);
                    assertThat(children).isNotEmpty().allMatch(FileAppender.class::isInstance);
                } else {
                    assertThat(appender).isInstanceOf(FileAppender.class);
                }
            }
        } finally {
            context.stop();
        }
    }

    @Test
    void withoutProProfileRootKeepsTheConsoleAppender() throws Exception {
        LoggerContext context = configuredLogging();
        try {
            assertThat(rootAppenders(context)).anyMatch(ConsoleAppender.class::isInstance);
        } finally {
            context.stop();
        }
    }

    private LoggerContext configuredLogging(String... profiles) throws Exception {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        LoggerContext context = new LoggerContext();
        context.putProperty("LOG_PATH", logs.toAbsolutePath().toString());
        try {
            // Use Boot's actual Spring profile processing with a separate logging context.
            // No application context, profile properties or global logging state are loaded.
            ReflectionTestUtils.invokeMethod(new LogbackLoggingSystem(getClass().getClassLoader()),
                    "configureByResourceUrl", new LoggingInitializationContext(environment), context,
                    RESOURCES.resolve("logback-spring.xml").toUri().toURL());
            assertThat(context.getStatusManager().getCopyOfStatusList())
                    .noneMatch(status -> status.getLevel() == Status.ERROR);
            return context;
        } catch (Exception | AssertionError failure) {
            context.stop();
            throw failure;
        }
    }

    private ArrayList<Appender<ILoggingEvent>> rootAppenders(LoggerContext context) {
        var appenders = new ArrayList<Appender<ILoggingEvent>>();
        context.getLogger(Logger.ROOT_LOGGER_NAME).iteratorForAppenders().forEachRemaining(appenders::add);
        return appenders;
    }
}
