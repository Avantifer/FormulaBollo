package formula.bollo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import formula.bollo.config.JwtConfig;
import formula.bollo.entity.Account;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.model.AccountDTO;
import formula.bollo.repository.AccountRepository;
import formula.bollo.repository.FantasyElectionRepository;

class AccountIdentityRateLimitTest {
    private final AccountRepository repository = mock(AccountRepository.class);
    private final EmailService mail = mock(EmailService.class);
    private final AtomicLong time = new AtomicLong();
    private final AccountAttemptLimiter limiter = AccountAttemptLimiter.withDefaults(time::get);
    private AccountService service;

    @BeforeEach
    void setup() {
        service = new AccountService(repository, Mappers.getMapper(AccountMapper.class), mock(JwtConfig.class),
                mail, Runnable::run, mock(PasswordEncoder.class), Clock.systemUTC(),
                mock(FantasyElectionRepository.class), mock(CacheNotifier.class));
        ReflectionTestUtils.setField(service, "attemptLimiter", limiter);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"invalid", "ana@", "@example.com", "ana..a@example.com", "ana@-example.com",
            "ana@deleted_account.invalid", "usér@example.com", "\u0131ris@example.com", "\u017fara@example.com",
            "ana@exámple.com", "ana\n@example.com"})
    void recoveryRejectsEmailsOutsideTheRegistrationAsciiFormat(String email) {
        assertThat(service.recoverPassword(email, "192.0.2.1").getStatusCode().value()).isEqualTo(400);
        verifyNoInteractions(repository, mail);
    }

    @ParameterizedTest
    @ValueSource(strings = {"é", "\u0131", "\u017f", "a"})
    void recoveryRejectsAnEmailLongerThanRegistrationAllows(String character) {
        String email = character.repeat(90) + "@example.com";
        assertThat(service.recoverPassword(email, "192.0.2.1").getStatusCode().value()).isEqualTo(400);
        verifyNoInteractions(repository, mail);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Síris@Example.com", "S\u0131ris@Example.com", "\u017firis@Example.com"})
    void recoveryUsesTheStoredMailboxBudgetForAnAccountResolvedByTheDatabase(String storedEmail) {
        Account account = account("siris", storedEmail);
        // Model the database resolution explicitly: H2 does not implement utf8mb4_general_ci.
        when(repository.findByEmail("siris@example.com")).thenReturn(List.of(account));
        // Seed prior requests for the stored mailbox, shared by recovery and confirmation.
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.recovery(storedEmail, "192.0.2.1")).isNull();
        }

        var blocked = service.recoverPassword("SIRIS@example.com", "192.0.2.1");
        assertThat(blocked.getStatusCode().value()).isEqualTo(429);
        assertThat(blocked.getHeaders().getFirst("Retry-After")).isNotNull();
        verifyNoInteractions(mail);

        // Known and unknown valid addresses still expose the same response on a fresh IP.
        var known = service.recoverPassword("siris@example.com", "192.0.2.2");
        var unknown = service.recoverPassword("unknown@example.com", "192.0.2.2");
        assertThat(known.getStatusCode().value()).isEqualTo(200);
        assertThat(unknown.getStatusCode()).isEqualTo(known.getStatusCode());
        assertThat(unknown.getBody()).isEqualTo(known.getBody());
    }

    @ParameterizedTest
    @CsvSource({"iris,\u0131ris", "sara,\u017fara"})
    void databaseEquivalentUsernamesShareThePerIpLoginBudget(String stored, String typed) {
        resolveBothUsernames(stored, typed);
        setLimits(2, 100);
        for (int i = 0; i < 2; i++) {
            assertThat(service.login(credentials(stored), "192.0.2.1", null).getStatusCode().value())
                    .isEqualTo(401);
        }

        var blocked = service.login(credentials(typed), "192.0.2.1", null);
        assertThat(blocked.getStatusCode().value()).isEqualTo(429);
        assertThat(blocked.getHeaders().getFirst("Retry-After")).isEqualTo("900");
        assertThat(service.login(credentials("unrelated"), "192.0.2.1", null).getStatusCode().value())
                .isEqualTo(401);
    }

    @ParameterizedTest
    @CsvSource({"iris,\u0131ris", "sara,\u017fara"})
    void databaseEquivalentUsernamesShareTheGlobalLoginDelay(String stored, String typed) {
        resolveBothUsernames(stored, typed);
        setLimits(100, 2);
        for (int i = 0; i < 2; i++) {
            assertThat(service.login(credentials(stored), "192.0.2." + i, null).getStatusCode().value())
                    .isEqualTo(401);
        }

        var blocked = service.login(credentials(typed), "192.0.2.3", null);
        assertThat(blocked.getStatusCode().value()).isEqualTo(429);
        assertThat(blocked.getHeaders().getFirst("Retry-After")).isEqualTo("1");
        assertThat(service.login(credentials("unrelated"), "192.0.2.3", null).getStatusCode().value())
                .isEqualTo(401);
    }

    private void resolveBothUsernames(String stored, String typed) {
        Account account = account(stored, stored + "@example.com");
        when(repository.findByUsername(stored)).thenReturn(List.of(account));
        when(repository.findByUsername(typed)).thenReturn(List.of(account));
    }

    private void setLimits(int perIp, int total) {
        ReflectionTestUtils.setField(service, "attemptLimiter", new AccountAttemptLimiter(
                Duration.ofMinutes(15), perIp, 100, 3, 100, 10, total, 10, time::get));
    }

    private Account account(String username, String email) {
        Account account = new Account();
        account.setId(1L);
        account.setUsername(username);
        account.setEmail(email);
        account.setPassword("stored-hash");
        return account;
    }

    private AccountDTO credentials(String username) {
        return new AccountDTO(null, username, "wrong-password", 0, null, 0);
    }
}
