package formula.bollo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.mapstruct.factory.Mappers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import formula.bollo.config.JwtConfig;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.model.AccountDTO;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:confirmation-resends;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR;LOCK_TIMEOUT=10000",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.sql.init.mode=never"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({AccountService.class, AccountConfirmationResendsJpaTest.Config.class})
@Isolated
class AccountConfirmationResendsJpaTest {
    @TestConfiguration
    static class Config {
        @Bean Clock clock() { return Clock.systemUTC(); }
        @Bean PasswordEncoder encoder() { return mock(PasswordEncoder.class); }
        @Bean Executor recoveryMailExecutor() { return Runnable::run; }
        @Bean EmailService emailService() { return mock(EmailService.class); }
        @Bean JwtConfig jwtConfig() { return mock(JwtConfig.class); }
        @Bean CacheNotifier cacheNotifier() { return mock(CacheNotifier.class); }
        @Bean AccountMapper accountMapper() { return Mappers.getMapper(AccountMapper.class); }
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired AutowireCapableBeanFactory beans;
    @Autowired EmailService mail;
    @Autowired PasswordEncoder encoder;
    private final AtomicLong time = new AtomicLong();
    private AccountService service;

    @BeforeEach
    void seed() {
        reset(mail, encoder);
        when(encoder.encode(anyString())).thenReturn("test-hash");
        // Future schema as a test-only H2 fixture; no production migration is applied or created.
        jdbc.execute("ALTER TABLE account ADD COLUMN IF NOT EXISTS confirmation_resends INT NOT NULL DEFAULT 0");
        jdbc.update("DELETE FROM account");
        jdbc.update("INSERT INTO account (username, password, admin, email, email_confirmed, token_version) "
                + "VALUES ('ana', 'test-hash', 0, 'ana@example.com', 0, 0)");
        service = freshService();
    }

    @Test
    void sixthConfirmationResendIsRejectedAfterWindowExpiryAndTwoServiceRestarts() {
        assertThat(persistedResends()).isZero();
        for (int restart = 0; restart < 3; restart++) {
            service = freshService();
            int requests = restart == 2 ? 1 : 2;
            for (int i = 0; i < requests; i++) {
                assertThat(service.resendConfirmation(() -> "ana", "session", "192.0.2.1")
                        .getStatusCode().value()).isEqualTo(200);
            }
        }
        time.addAndGet(Duration.ofDays(365).toNanos());

        assertThat(service.resendConfirmation(() -> "ana", "session", "192.0.2.2")
                .getStatusCode().value()).isEqualTo(429);
        assertThat(persistedResends()).isEqualTo(5);
        verify(mail, times(5)).sendSimpleMessage(eq("ana@example.com"), anyString(), anyString());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account WHERE username = 'ana'", Integer.class))
                .as("An unconfirmed account is retained after its resend budget expires").isEqualTo(1);

        jdbc.update("UPDATE account SET email_confirmed = 1 WHERE username = 'ana'");
        for (int i = 0; i < 6; i++) {
            assertThat(service.resendConfirmation(() -> "ana", "session", "192.0.2.2")
                    .getStatusCode().value()).isEqualTo(200);
        }
        assertThat(persistedResends()).isEqualTo(5);
        verify(mail, times(5)).sendSimpleMessage(eq("ana@example.com"), anyString(), anyString());
    }

    @Test
    void acceptedResendsPersistAndWindowRejectionsDoNotConsumeTheLifetimeBudget() {
        for (int i = 0; i < 3; i++) {
            assertThat(service.resendConfirmation(() -> "ana", "session", "192.0.2.1")
                    .getStatusCode().value()).isEqualTo(200);
        }
        var windowRejection = service.resendConfirmation(() -> "ana", "session", "192.0.2.1");
        assertThat(windowRejection.getStatusCode().value()).isEqualTo(429);
        assertThat(windowRejection.getHeaders().getFirst("Retry-After")).isEqualTo("900");
        assertThat(persistedResends()).isEqualTo(3);

        time.addAndGet(Duration.ofMinutes(15).toNanos());
        for (int i = 0; i < 2; i++) {
            assertThat(service.resendConfirmation(() -> "ana", "session", "192.0.2.1")
                    .getStatusCode().value()).isEqualTo(200);
        }
        assertThat(service.resendConfirmation(() -> "ana", "session", "192.0.2.1")
                .getStatusCode().value()).isEqualTo(429);
        assertThat(persistedResends()).isEqualTo(5);
        verify(mail, times(5)).sendSimpleMessage(eq("ana@example.com"), anyString(), anyString());
    }

    @Test
    void concurrentResendsAcrossServiceInstancesClaimTheLastSlotAtomically() throws Exception {
        jdbc.update("UPDATE account SET confirmation_resends = 4 WHERE username = 'ana'");
        AccountService otherInstance = freshService();
        CountDownLatch ready = new CountDownLatch(12);
        CountDownLatch start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(12)) {
            var requests = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 12; i++) {
                AccountService instance = i % 2 == 0 ? service : otherInstance;
                String ip = "192.0.2." + i;
                requests.add(workers.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    return instance.resendConfirmation(() -> "ana", "session", ip).getStatusCode().value();
                }));
            }
            try {
                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            } finally {
                start.countDown();
            }
            var statuses = new ArrayList<Integer>();
            for (var request : requests) statuses.add(request.get(15, TimeUnit.SECONDS));
            assertThat(statuses).containsOnly(200, 429);
            assertThat(statuses.stream().filter(status -> status == 200).count()).isEqualTo(1);
            assertThat(statuses.stream().filter(status -> status == 429).count()).isEqualTo(11);
        }
        assertThat(persistedResends()).isEqualTo(5);
        verify(mail).sendSimpleMessage(eq("ana@example.com"), anyString(), anyString());
    }

    @Test
    void registrationMailDoesNotConsumeAnyOfTheFivePersistedResends() {
        assertThat(service.register(new AccountDTO(null, "new-user", "password", 0, "new@example.com", 0),
                "192.0.2.10").getStatusCode().value()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT confirmation_resends FROM account WHERE username = 'new-user'",
                Integer.class)).isZero();
        for (int i = 0; i < 5; i++) {
            assertThat(service.resendConfirmation(() -> "new-user", "session", "192.0.2." + i)
                    .getStatusCode().value()).isEqualTo(200);
        }
        assertThat(service.resendConfirmation(() -> "new-user", "session", "192.0.2.20")
                .getStatusCode().value()).isEqualTo(429);
        assertThat(jdbc.queryForObject("SELECT confirmation_resends FROM account WHERE username = 'new-user'",
                Integer.class)).isEqualTo(5);
        verify(mail, times(6)).sendSimpleMessage(eq("new@example.com"), anyString(), anyString());
    }

    private int persistedResends() {
        return jdbc.queryForObject("SELECT confirmation_resends FROM account WHERE username = 'ana'", Integer.class);
    }

    @Test
    void confirmedAccountReturnsItsStatusWithoutSchedulingOrConsumingAResend() {
        jdbc.update("UPDATE account SET email_confirmed = 1 WHERE username = 'ana'");
        var response = service.resendConfirmation(() -> "ana", "session", "192.0.2.1");
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo("Tu correo ya está confirmado");
        assertThat(persistedResends()).isZero();
        verifyNoInteractions(mail);
    }

    @Test
    void acceptedResendOnlyPromisesScheduling() {
        var response = service.resendConfirmation(() -> "ana", "session", "192.0.2.1");
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo("Se enviará el correo de confirmación");
        assertThat(persistedResends()).isEqualTo(1);
    }

    @Test
    void executorRejectionReturnsUnavailable() {
        rejectMail();
        var response = service.resendConfirmation(() -> "ana", "session", "192.0.2.1");
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).isEqualTo("No se ha podido programar el correo. Inténtalo más tarde");
        verifyNoInteractions(mail);
    }

    @Test
    void executorRejectionRestoresTheLastResendSoItCanBeRetried() {
        jdbc.update("UPDATE account SET confirmation_resends = 4 WHERE username = 'ana'");
        rejectMail();
        service.resendConfirmation(() -> "ana", "session", "192.0.2.1");
        assertThat(persistedResends()).isEqualTo(4);
        service = freshService();
        assertThat(service.resendConfirmation(() -> "ana", "session", "192.0.2.2")
                .getStatusCode().value()).isEqualTo(200);
        assertThat(persistedResends()).isEqualTo(5);
        verify(mail).sendSimpleMessage(eq("ana@example.com"), anyString(), anyString());
    }

    private void rejectMail() {
        ReflectionTestUtils.setField(service, "recoveryMailExecutor", (Executor) task -> {
            throw new RejectedExecutionException("queue full");
        });
    }

    private AccountService freshService() {
        // Includes Spring transaction advice, with a fresh limiter as on a server restart.
        AccountService instance = beans.createBean(AccountService.class);
        ReflectionTestUtils.setField(instance, "attemptLimiter", AccountAttemptLimiter.withDefaults(time::get));
        return instance;
    }
}
