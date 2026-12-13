package formula.bollo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mapstruct.factory.Mappers;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import formula.bollo.config.JwtConfig;
import formula.bollo.config.SecurityConfigurer;
import formula.bollo.entity.Account;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.model.AccountDTO;
import formula.bollo.repository.AccountRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:account-lifecycle-regressions;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR;LOCK_TIMEOUT=10000",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.sql.init.mode=never"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({AccountService.class, AccountLifecycleRegressionJpaTest.Config.class})
@Isolated
class AccountLifecycleRegressionJpaTest {
    @TestConfiguration
    static class Config {
        @Bean Clock clock() { return Clock.systemUTC(); }
        @Bean PasswordEncoder encoder() { return spy(SecurityConfigurer.passwordEncoder()); }
        @Bean Executor recoveryMailExecutor() { return Runnable::run; }
        @Bean EmailService emailService() { return mock(EmailService.class); }
        @Bean JwtConfig jwtConfig() { return mock(JwtConfig.class); }
        @Bean CacheNotifier cacheNotifier() { return mock(CacheNotifier.class); }
        @Bean AccountMapper accountMapper() { return Mappers.getMapper(AccountMapper.class); }
    }

    @Autowired AccountService service;
    @Autowired AccountRepository accounts;
    @Autowired PasswordEncoder encoder;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    private Long accountId;

    @BeforeEach
    void seed() {
        reset(encoder);
        accounts.deleteAll();
        Account account = new Account();
        account.setUsername("ana");
        account.setEmail("ana@example.com");
        account.setPassword(encoder.encode("old-password"));
        account.setEmailConfirmed(true);
        accountId = accounts.saveAndFlush(account).getId();
    }

    @ParameterizedTest
    @CsvSource({"session,password", "session,version", "recovery,password", "recovery,version",
            "delete,password", "delete,version"})
    void committedCredentialChangeBetweenVerificationAndLockIsNotOverwritten(String action, String change) {
        String originalHash = accounts.findById(accountId).orElseThrow().getPassword();
        String concurrentHash = encoder.encode("concurrent-password");
        doAnswer(call -> {
            // This managed instance would be reused, stale, by the locking query unless detached/refreshed.
            Account verified = accounts.findById(accountId).orElseThrow();
            assertThat(em.contains(verified)).isTrue();
            assertThat(em.getLockMode(verified)).isEqualTo(LockModeType.NONE);
            TransactionTemplate concurrent = new TransactionTemplate(transactions);
            concurrent.setPropagationBehavior(Propagation.REQUIRES_NEW.value());
            concurrent.executeWithoutResult(status -> {
                if ("password".equals(change)) {
                    jdbc.update("UPDATE account SET password = ? WHERE id = ?", concurrentHash, accountId);
                } else {
                    jdbc.update("UPDATE account SET token_version = token_version + 1 WHERE id = ?", accountId);
                }
            });
            assertThat(verified.getPassword()).isEqualTo(originalHash);
            assertThat(verified.getTokenVersion()).isZero();
            return call.callRealMethod();
        }).when(encoder).encode(anyString());

        var response = "delete".equals(action) ? deleteAccount()
                : service.changePassword(() -> "ana", "new-password", "old-password", action, "192.0.2.1", null);

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).isEqualTo("La cuenta ha cambiado. Vuelve a intentarlo");
        Account stored = accounts.findById(accountId).orElseThrow();
        assertThat(stored.getPassword()).isEqualTo("password".equals(change) ? concurrentHash : originalHash);
        assertThat(stored.getTokenVersion()).isEqualTo("version".equals(change) ? 1 : 0);
        assertThat(stored.getDeletedAt()).isNull();
        assertThat(stored.getUsername()).isEqualTo("ana");
    }

    @Test
    void deletionCannotBeBlockedByPreregisteringTheLegacyAnonymousEmail() {
        String oldAnonymousEmail = "~" + accountId + "@deleted.invalid";
        assertThat(service.register(new AccountDTO(null, "attacker", "password", 0, oldAnonymousEmail, 0),
                "192.0.2.10").getStatusCode().value()).isEqualTo(200);

        assertThat(deleteAccount().getStatusCode().value()).isEqualTo(200);
        Account deleted = accounts.findById(accountId).orElseThrow();
        assertThat(deleted.getDeletedAt()).isNotNull();
        assertThat(deleted.getEmail()).isEqualTo("~" + accountId + "@deleted_account.invalid");
        assertThat(accounts.findByUsername("attacker")).singleElement()
                .satisfies(attacker -> assertThat(attacker.getEmail()).isEqualTo(oldAnonymousEmail));
        assertThat(service.register(new AccountDTO(null, "another", "password", 0, deleted.getEmail(), 0),
                "192.0.2.11").getStatusCode().value()).isEqualTo(400);
    }

    @ParameterizedTest
    @CsvSource({"session,deleted.invalid", "recovery,deleted.invalid",
            "session,deleted_account.invalid", "recovery,deleted_account.invalid"})
    void passwordChangeRefusesDeletedAtForBothAnonymousEmailFormats(String purpose, String domain) {
        String username = "~" + accountId;
        LocalDateTime deletedAt = LocalDateTime.of(2026, 12, 1, 12, 0);
        jdbc.update("UPDATE account SET username = ?, email = ?, deleted_at = ? WHERE id = ?",
                username, username + "@" + domain, deletedAt, accountId);
        Account before = accounts.findById(accountId).orElseThrow();
        assertThat(service.me(() -> username).getStatusCode().value()).isEqualTo(403);

        var response = service.changePassword(() -> username, "new-password", "old-password", purpose,
                "192.0.2.1", null);
        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(accounts.findById(accountId).orElseThrow()).isEqualTo(before);
    }

    @Test
    void passwordChangeCannotResurrectAnAccountDeletedConcurrently() throws Exception {
        var workers = Executors.newFixedThreadPool(2);
        CountDownLatch deleted = new CountDownLatch(1);
        CountDownLatch commitDeletion = new CountDownLatch(1);
        AtomicInteger deletingSession = new AtomicInteger();
        Future<?> deletion = workers.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            deletingSession.set(jdbc.queryForObject("SELECT SESSION_ID()", Integer.class));
            assertThat(deleteAccount().getStatusCode().value()).isEqualTo(200);
            deleted.countDown();
            try {
                assertThat(commitDeletion.await(10, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new AssertionError(exception);
            }
        }));
        Future<org.springframework.http.ResponseEntity<String>> change = null;
        try {
            assertThat(deleted.await(5, TimeUnit.SECONDS)).isTrue();
            // Deliberately no caller transaction: changePassword must own its transaction and lock.
            change = workers.submit(() -> service.changePassword(() -> "ana", "new-password", null,
                    "recovery", "192.0.2.2", null));
            boolean blocked = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!change.isDone() && System.nanoTime() < deadline) {
                if (jdbc.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS WHERE BLOCKER_ID = ?",
                        Integer.class, deletingSession.get()) > 0) {
                    blocked = true;
                    break;
                }
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
            }
            if (change.isDone()) change.get(1, TimeUnit.SECONDS);
            assertThat(blocked).as("Observed a database wait on the deletion transaction").isTrue();
            commitDeletion.countDown();
            deletion.get(5, TimeUnit.SECONDS);
            var response = change.get(5, TimeUnit.SECONDS);
            Account stored = accounts.findById(accountId).orElseThrow();
            assertThat(stored.getDeletedAt()).as("A password change cannot undo committed deletion").isNotNull();
            assertThat(stored.getUsername()).isEqualTo("~" + accountId);
            assertThat(stored.getEmail()).isEqualTo("~" + accountId + "@deleted_account.invalid");
            assertThat(encoder.matches("new-password", stored.getPassword())).isFalse();
            assertThat(response.getStatusCode().value()).isEqualTo(403);
        } finally {
            commitDeletion.countDown();
            try {
                deletion.get(5, TimeUnit.SECONDS);
                if (change != null) change.get(5, TimeUnit.SECONDS);
            } finally {
                workers.shutdownNow();
                assertThat(workers.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
            }
        }
    }

    @Test
    void deletionAuditIsSilentUntilCommitAndWrittenOnceAfterCommit() {
        captureAudit(logs -> {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                assertThat(deleteAccount().getStatusCode().value()).isEqualTo(200);
                assertThat(logs.list).as("Deletion has not committed yet").isEmpty();
            });
            assertThat(accounts.findById(accountId).orElseThrow().getDeletedAt()).isNotNull();
            assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                    .containsExactly("Cuenta eliminada: id=" + accountId);
        });
    }

    @Test
    void rolledBackDeletionDoesNotWriteASuccessAudit() {
        captureAudit(logs -> {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                assertThat(deleteAccount().getStatusCode().value()).isEqualTo(200);
                status.setRollbackOnly();
            });
            assertThat(accounts.findById(accountId).orElseThrow().getDeletedAt()).isNull();
            assertThat(logs.list).isEmpty();
        });
    }

    @Test
    void failedCommitDoesNotWriteADeletionSuccessAudit() {
        captureAudit(logs -> {
            assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                assertThat(deleteAccount().getStatusCode().value()).isEqualTo(200);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) {
                        throw new IllegalStateException("simulated commit failure");
                    }
                });
            })).isInstanceOf(IllegalStateException.class).hasMessage("simulated commit failure");
            assertThat(accounts.findById(accountId).orElseThrow().getDeletedAt()).isNull();
            assertThat(logs.list).isEmpty();
        });
    }

    private org.springframework.http.ResponseEntity<String> deleteAccount() {
        return service.deleteMe(() -> "ana", "old-password", "session", "192.0.2.1", null);
    }

    private void captureAudit(Consumer<ListAppender<ILoggingEvent>> assertions) {
        Logger logger = (Logger) LoggerFactory.getLogger(AccountService.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            assertions.accept(logs);
        } finally {
            logger.detachAppender(logs);
            logs.stop();
        }
    }
}
