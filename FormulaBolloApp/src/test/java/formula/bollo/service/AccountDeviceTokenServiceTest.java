package formula.bollo.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.mapstruct.factory.Mappers;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import formula.bollo.config.JwtConfig;
import formula.bollo.entity.Account;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.model.AccountDTO;
import formula.bollo.repository.AccountRepository;
import formula.bollo.repository.FantasyElectionRepository;
import io.jsonwebtoken.Jwts;

class AccountDeviceTokenServiceTest {
    private final AccountRepository repository = mock(AccountRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final AccountMapper mapper = Mappers.getMapper(AccountMapper.class);
    private final JwtConfig jwt = new JwtConfig();
    private final AtomicLong time = new AtomicLong();
    private final Account account = new Account(1L, "ana", "hash", 0, "ana@example.com", true, null, 0, 0);
    private AccountService service;

    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(jwt, "secret", "obviously-fake-test-secret-for-device-service-tests-only");
        when(repository.findByUsername("ana")).thenReturn(List.of(account));
        when(repository.findByUsernameForUpdate("ana")).thenReturn(List.of(account));
        when(encoder.matches("correct-password", "hash")).thenReturn(true);
        when(encoder.encode("new-password")).thenReturn("nuevo hash");
        service = new AccountService(repository, mapper, jwt, mock(EmailService.class), Runnable::run,
                encoder, Clock.systemUTC(), mock(FantasyElectionRepository.class), mock(CacheNotifier.class));
        ReflectionTestUtils.setField(service, "entityManager", mock(jakarta.persistence.EntityManager.class));
        ReflectionTestUtils.setField(service, "attemptLimiter",
                new AccountAttemptLimiter(Duration.ofMinutes(15), 3, 5, 3, 20, 10, 2, 10, time::get));
    }

    private AccountDTO credentials(String password) {
        return new AccountDTO(null, "ana", password, 0, null, 0);
    }

    private String device() {
        return jwt.generateDeviceToken(mapper.accountToAccountDTO(account));
    }

    private String deviceToken(String invalid) {
        if (invalid == null || invalid.isEmpty() || "garbage".equals(invalid)) return invalid;
        return switch (invalid) {
            case "session" -> jwt.generateToken(mapper.accountToAccountDTO(account));
            case "recovery" -> jwt.generateRecoveryToken(mapper.accountToAccountDTO(account));
            case "otherAccount" -> jwt.generateDeviceToken(new AccountDTO(2L, "otra", "hash", 0, null, 0));
            case "signature", "expired", "noExpiration" -> {
                var claims = new HashMap<String, Object>(jwt.extractAllClaims(device()));
                if ("expired".equals(invalid)) claims.put("exp", java.util.Date.from(java.time.Instant.now().minusSeconds(1)));
                if ("noExpiration".equals(invalid)) claims.remove("exp");
                yield Jwts.builder().claims(claims).signWith("signature".equals(invalid)
                        ? io.jsonwebtoken.security.Keys.hmacShaKeyFor("x".repeat(64).getBytes(java.nio.charset.StandardCharsets.UTF_8))
                        : jwt.getKey()).compact();
            }
            default -> device();
        };
    }

    private void delayAccount() {
        for (int i = 0; i < 2; i++) {
            assertEquals(401, service.login(credentials("wrong"), "attacker-" + i, null).getStatusCode().value());
        }
        clearInvocations(repository, encoder);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"garbage", "signature", "expired", "noExpiration", "session", "recovery", "otherAccount",
            "changedPassword", "deleted", "missing"})
    void invalidDeviceDoesNotBypassTheAccountDelay(String invalid) {
        String token = deviceToken(invalid);
        delayAccount();
        if (invalid != null && !invalid.isEmpty()) switch (invalid) {
            case "changedPassword" -> account.setPassword("nuevo hash");
            case "deleted" -> account.setDeletedAt(java.time.LocalDateTime.now());
            case "missing" -> when(repository.findByUsername("ana")).thenReturn(List.of());
        }
        var response = service.login(credentials("correct-password"), "new-ip", token);
        assertEquals(429, response.getStatusCode().value());
        assertEquals("1", response.getHeaders().getFirst("Retry-After"));
        verifyNoInteractions(encoder);
    }

    @ParameterizedTest
    @ValueSource(strings = {"garbage", "signature", "expired", "noExpiration", "session", "recovery"})
    void invalidDeviceDuringAccountDelayStopsAfterResolvingTheAccount(String invalid) {
        String token = deviceToken(invalid);
        delayAccount();

        var response = service.login(credentials("correct-password"), "new-ip", token);

        assertEquals(429, response.getStatusCode().value());
        verify(repository).findByUsername("ana");
        verifyNoInteractions(encoder);
    }

    @Test
    void validDeviceUsesTheTypedUsernameAndReturnsSessionAndDeviceTokens() {
        String token = device();
        delayAccount();
        when(repository.findByUsername("ANA")).thenReturn(List.of(account));
        AccountDTO input = credentials("correct-password");
        input.setUsername("ANA");
        var response = service.login(input, "new-ip", token);
        assertEquals(200, response.getStatusCode().value());
        assertEquals("session", jwt.extractAllClaims(response.getBody()).get("purpose"));
        assertTrue(jwt.isValidDeviceToken(response.getHeaders().getFirst(JwtConfig.DEVICE_TOKEN_HEADER), mapper.accountToAccountDTO(account)));
        verify(repository).findByUsername("ANA");
        verify(repository, never()).findByUsername("ana");
    }

    @Test
    void undelayedLoginHasOnlyTheAuthenticationLookup() {
        assertEquals(200, service.login(credentials("correct-password"), "new-ip", device()).getStatusCode().value());
        verify(repository).findByUsername("ana");
    }

    @Test
    void accountIpLimitRejectsAfterResolvingTheAccountWithoutCheckingThePassword() {
        String token = device();
        delayAccount();
        for (int i = 0; i < 3; i++) {
            assertEquals(401, service.login(credentials("wrong"), "same-ip", token).getStatusCode().value());
        }
        clearInvocations(repository, encoder);
        assertEquals(429, service.login(credentials("correct-password"), "same-ip", token).getStatusCode().value());
        verify(repository).findByUsername("ana");
        verifyNoInteractions(encoder);
    }

    @Test
    void ipLimitRejectsWithoutCheckingThePassword() {
        String token = device();
        delayAccount();
        for (int i = 0; i < 5; i++) {
            var input = new AccountDTO(null, "missing-" + i, "wrong", 0, null, 0);
            assertEquals(401, service.login(input, "same-ip", null).getStatusCode().value());
        }
        clearInvocations(repository, encoder);
        assertEquals(429, service.login(credentials("correct-password"), "same-ip", token).getStatusCode().value());
        verify(repository).findByUsername("ana");
        verifyNoInteractions(encoder);
    }

    @ParameterizedTest
    @ValueSource(strings = {"session", "recovery"})
    void passwordChangeReturnsDeviceForTheNewHashDuringDelay(String purpose) {
        String oldDevice = device();
        delayAccount();
        var response = service.changePassword(() -> "ana", "new-password", "correct-password", purpose, "new-ip", oldDevice);
        assertEquals(200, response.getStatusCode().value());
        assertEquals("Se ha cambiado la contraseña correctamente", response.getBody());
        assertFalse(jwt.isValidDeviceToken(oldDevice, mapper.accountToAccountDTO(account)));
        assertTrue(jwt.isValidDeviceToken(response.getHeaders().getFirst(JwtConfig.DEVICE_TOKEN_HEADER), mapper.accountToAccountDTO(account)));
        var order = inOrder(repository, encoder);
        order.verify(repository).findByUsername("ana");
        if ("session".equals(purpose)) order.verify(encoder).matches("correct-password", "hash");
        else verify(encoder, never()).matches(any(), any());
        order.verify(encoder).encode("new-password");
        order.verify(repository).findByUsernameForUpdate("ana");
        verify(repository).save(account);
    }

    @Test
    void deletionDuringDelayVerifiesTheLoadedAccountAndReturnsNoDevice() {
        String token = device();
        delayAccount();
        var response = service.deleteMe(() -> "ana", "correct-password", "session", "new-ip", token);
        assertEquals(200, response.getStatusCode().value());
        assertNull(response.getHeaders().getFirst(JwtConfig.DEVICE_TOKEN_HEADER));
        assertNotNull(account.getDeletedAt());
        var order = inOrder(repository, encoder);
        order.verify(repository).findByUsername("ana");
        order.verify(encoder).matches("correct-password", "hash");
        order.verify(encoder).encode(anyString());
        order.verify(repository).findByUsernameForUpdate("ana");
        verify(repository).save(account);
    }

    @ParameterizedTest
    @CsvSource({"session,password", "session,version", "session,deleted",
            "recovery,password", "recovery,version", "recovery,deleted",
            "delete,password", "delete,version", "delete,deleted"})
    void changedCredentialsUnderLockReturnConflictWithoutWriting(String action, String change) {
        Account locked = new Account(1L, "ana", "hash", 0, "ana@example.com", true, null, 0, 0);
        switch (change) {
            case "password" -> locked.setPassword("concurrent hash");
            case "version" -> locked.setTokenVersion(1);
            case "deleted" -> locked.setDeletedAt(java.time.LocalDateTime.now());
        }
        when(repository.findByUsernameForUpdate("ana")).thenReturn(List.of(locked));

        var response = "delete".equals(action)
                ? service.deleteMe(() -> "ana", "correct-password", "session", "ip", null)
                : service.changePassword(() -> "ana", "new-password", "correct-password", action, "ip", null);

        assertEquals(409, response.getStatusCode().value());
        assertEquals("La cuenta ha cambiado. Vuelve a intentarlo", response.getBody());
        assertNull(response.getHeaders().getFirst(JwtConfig.DEVICE_TOKEN_HEADER));
        verify(repository, never()).save(any());
        assertEquals("password".equals(change) ? "concurrent hash" : "hash", locked.getPassword());
        assertEquals("ana", locked.getUsername());
    }
}
