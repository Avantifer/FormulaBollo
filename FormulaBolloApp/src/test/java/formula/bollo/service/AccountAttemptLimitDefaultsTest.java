package formula.bollo.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.util.concurrent.Executor;
import java.util.stream.Stream;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import formula.bollo.config.JwtConfig;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.repository.AccountRepository;
import formula.bollo.repository.FantasyElectionRepository;

class AccountAttemptLimitDefaultsTest {
    enum Builder { PLAIN, SPRING }

    static Stream<Builder> builders() { return Stream.of(Builder.values()); }

    private static Fixture build(Builder builder) {
        if (builder == Builder.SPRING) {
            var context = new AnnotationConfigApplicationContext(Config.class);
            return new Fixture(context.getBean(AccountService.class), context);
        }
        return new Fixture(newService(), null);
    }

    private static AccountService newService() {
        return new AccountService(mock(AccountRepository.class), mock(AccountMapper.class), mock(JwtConfig.class),
                mock(EmailService.class), (Executor) Runnable::run,
                mock(org.springframework.security.crypto.password.PasswordEncoder.class), Clock.systemUTC(),
                mock(FantasyElectionRepository.class), mock(CacheNotifier.class));
    }

    private record Fixture(AccountService service, AnnotationConfigApplicationContext context) implements AutoCloseable {
        AccountAttemptLimiter limiter() { return (AccountAttemptLimiter) ReflectionTestUtils.getField(service, "attemptLimiter"); }
        @Override public void close() { if (context != null) context.close(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class Config {
        @Bean AccountRepository repository() { return mock(AccountRepository.class); }
        @Bean AccountMapper mapper() { return mock(AccountMapper.class); }
        @Bean JwtConfig jwt() { return mock(JwtConfig.class); }
        @Bean EmailService email() { return mock(EmailService.class); }
        @Bean EntityManager entityManager() { return mock(EntityManager.class); }
        @Bean AccountService accountService(AccountRepository repository, AccountMapper mapper, JwtConfig jwt, EmailService email) {
            var service = new AccountService(repository, mapper, jwt, email, Runnable::run,
                    mock(org.springframework.security.crypto.password.PasswordEncoder.class), Clock.systemUTC(),
                    mock(FantasyElectionRepository.class), mock(CacheNotifier.class));
            ReflectionTestUtils.setField(service, "entityManager", mock(EntityManager.class));
            return service;
        }
    }

    private static ResponseEntity<String> failure() { return ResponseEntity.status(401).body("invalid"); }

    @ParameterizedTest
    @MethodSource("builders")
    void loginAccountDefaultIsTenAndWindowIsFifteenMinutes(Builder builder) {
        try (var fixture = build(builder)) {
            var limiter = fixture.limiter();
            for (int i = 0; i < 10; i++) assertEquals(401, limiter.login("account", "ip", null, () -> false, AccountAttemptLimitDefaultsTest::failure).getStatusCode().value());
            var blocked = limiter.login("account", "ip", null, () -> false, AccountAttemptLimitDefaultsTest::failure);
            assertEquals(429, blocked.getStatusCode().value());
            assertEquals("900", blocked.getHeaders().getFirst("Retry-After"));
        }
    }

    @ParameterizedTest
    @MethodSource("builders")
    void loginIpDefaultIsThirty(Builder builder) {
        try (var fixture = build(builder)) {
            var limiter = fixture.limiter();
            for (int i = 0; i < 30; i++) assertEquals(401, limiter.login("user" + i, "ip", null, () -> false, AccountAttemptLimitDefaultsTest::failure).getStatusCode().value());
            assertEquals(429, limiter.login("another-user", "ip", null, () -> false, AccountAttemptLimitDefaultsTest::failure).getStatusCode().value());
        }
    }

    @ParameterizedTest
    @MethodSource("builders")
    void recoveryEmailAndIpDefaultIsThree(Builder builder) {
        try (var fixture = build(builder)) {
            var limiter = fixture.limiter();
            for (int i = 0; i < 3; i++) assertNull(limiter.recovery("email@example.com", "ip"));
            assertEquals(429, limiter.recovery("email@example.com", "ip").getStatusCode().value());
        }
    }

    @ParameterizedTest
    @MethodSource("builders")
    void recoveryIpDefaultIsTwenty(Builder builder) {
        try (var fixture = build(builder)) {
            var limiter = fixture.limiter();
            for (int i = 0; i < 20; i++) assertNull(limiter.recovery("email" + i + "@example.com", "ip"));
            assertEquals(429, limiter.recovery("another@example.com", "ip").getStatusCode().value());
        }
    }

    @ParameterizedTest
    @MethodSource("builders")
    void recoveryEmailTotalDefaultIsTenAcrossIps(Builder builder) {
        try (var fixture = build(builder)) {
            var limiter = fixture.limiter();
            for (int i = 0; i < 10; i++) assertNull(limiter.recovery("email@example.com", "ip" + i));
            assertEquals(429, limiter.recovery("email@example.com", "new-ip").getStatusCode().value());
        }
    }

    @ParameterizedTest
    @MethodSource("builders")
    void loginAccountTotalDefaultAllowsFiftyFailuresThenDelays(Builder builder) {
        try (var fixture = build(builder)) {
            var limiter = fixture.limiter();
            for (int i = 0; i < 49; i++) assertEquals(401, limiter.login("account", "ip" + i, null, () -> false, AccountAttemptLimitDefaultsTest::failure).getStatusCode().value());
            assertEquals(401, limiter.login("account", "ip49", null, () -> false, AccountAttemptLimitDefaultsTest::failure).getStatusCode().value());
            var blocked = limiter.login("account", "new-ip", null, () -> false, AccountAttemptLimitDefaultsTest::failure);
            assertEquals(429, blocked.getStatusCode().value());
            assertEquals("1", blocked.getHeaders().getFirst("Retry-After"));
        }
    }

    @ParameterizedTest
    @MethodSource("builders")
    void registerIpDefaultIsTen(Builder builder) {
        try (var fixture = build(builder)) {
            var limiter = fixture.limiter();
            for (int i = 0; i < 10; i++) assertNull(limiter.register("ip"));
            assertEquals(429, limiter.register("ip").getStatusCode().value());
        }
    }
}
