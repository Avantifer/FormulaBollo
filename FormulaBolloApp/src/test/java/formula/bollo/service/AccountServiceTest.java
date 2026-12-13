package formula.bollo.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.util.ReflectionTestUtils;

import formula.bollo.config.JwtConfig;
import formula.bollo.config.TruncatingBCryptPasswordEncoder;
import formula.bollo.entity.Account;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.model.AccountDTO;
import formula.bollo.repository.AccountRepository;

@ExtendWith(MockitoExtension.class)
@Isolated // OutputCaptureExtension sustituye streams globales: no compartirlos con otros tests.
class AccountServiceTest {

    private AccountService accountService;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private AccountMapper accountMapper;

    @Mock
    private JwtConfig jwtConfig;

    @Mock
    private EmailService emailService;

    AccountDTO accountDTO;
    Account account;
    TruncatingBCryptPasswordEncoder realEncoder = new TruncatingBCryptPasswordEncoder();

    @BeforeEach
    void beforeAll() {
        org.mockito.Mockito.lenient().when(accountRepository.save(any(Account.class))).thenAnswer(call -> call.getArgument(0));
        org.mockito.Mockito.lenient().when(accountMapper.accountToAccountDTO(any(Account.class))).thenAnswer(call ->
                org.mapstruct.factory.Mappers.getMapper(AccountMapper.class).accountToAccountDTO(call.getArgument(0)));
        org.mockito.Mockito.lenient().when(accountMapper.accountDTOToAccount(any())).thenAnswer(call ->
                org.mapstruct.factory.Mappers.getMapper(formula.bollo.mapper.AccountMapper.class)
                        .accountDTOToAccount(call.getArgument(0)));
        accountService = new AccountService(accountRepository, accountMapper, jwtConfig, emailService, Runnable::run, formula.bollo.config.SecurityConfigurer.passwordEncoder(),
                java.time.Clock.systemUTC(), org.mockito.Mockito.mock(formula.bollo.repository.FantasyElectionRepository.class),
                org.mockito.Mockito.mock(formula.bollo.service.CacheNotifier.class));
        ReflectionTestUtils.setField(accountService, "entityManager", org.mockito.Mockito.mock(jakarta.persistence.EntityManager.class));
        accountDTO = new AccountDTO();
        account = new Account();
    }

    @Test
    void loginBadCredentials() {
        accountDTO = new AccountDTO(1L, "Avantifer", "123", 1, "email@mail.com", 0);
        account = new Account(1L, "Avantifer", "111", 1, "email@mail.com", true, null, 0, 0);

        when(accountRepository.findByUsername(anyString())).thenReturn(Arrays.asList(account));

        ResponseEntity<String> response = accountService.login(accountDTO, "192.0.2.1", null);

        assertEquals("Las credenciales no son válidas", response.getBody());
        assertEquals(401, response.getStatusCode().value());
    }

    @Test
    void losingRecoveryExchangeReturnsBadRequestWithoutIssuingAToken() {
        account = new Account(1L, "ana", "hash", 0, "ana@example.com", true, null, 0, 0);
        when(jwtConfig.extractUsername("recovery-link")).thenReturn("ana");
        when(jwtConfig.extractExpiration("recovery-link")).thenReturn(new java.util.Date(System.currentTimeMillis() + 60000));
        when(jwtConfig.extractClaim(eq("recovery-link"), any())).thenReturn("recovery");
        when(jwtConfig.extractAllClaims("recovery-link"))
                .thenReturn(io.jsonwebtoken.Jwts.claims().add("purpose", "recovery").build());
        when(accountRepository.findByUsername("ana")).thenReturn(java.util.List.of(account));
        when(jwtConfig.validateToken(eq("recovery-link"), any())).thenReturn(true);
        when(accountRepository.incrementTokenVersionIfCurrent("ana", 0)).thenReturn(0);

        var response = accountService.exchangeRecoveryToken("recovery-link");

        assertEquals(400, response.getStatusCode().value());
        assertEquals("El enlace no es válido o ha caducado", response.getBody());
        org.mockito.Mockito.verify(jwtConfig, org.mockito.Mockito.never()).generateRecoveryToken(any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void rejectedConfirmationLogsOnlyTheAccountId(CapturedOutput output) {
        account = new Account(179L, "ana", "hash", 0, "private@example.com", false, null, 0, 0);
        when(accountRepository.findByUsername("ana")).thenReturn(java.util.List.of(account));
        when(accountRepository.claimConfirmationResend(179L)).thenReturn(1);
        ReflectionTestUtils.setField(accountService, "recoveryMailExecutor", (java.util.concurrent.Executor) task -> {
            throw new java.util.concurrent.RejectedExecutionException("private@example.com http://localhost/secret");
        });
        accountService.resendConfirmation(() -> "ana", "session", "192.0.2.1");
        assertTrue(output.getAll().contains("Cola de confirmacion llena; no se ha programado el correo: cuenta=179"), output.getAll());
        assertFalse(output.getAll().contains("private@example.com"), output.getAll());
        assertFalse(output.getAll().contains("http://localhost/secret"), output.getAll());
        verifyNoInteractions(jwtConfig, emailService);
    }

    @Test
    void executorRejectionPreservesRegistrationAndRecoveryResponses() {
        ReflectionTestUtils.setField(accountService, "recoveryMailExecutor", (java.util.concurrent.Executor) task -> {
            throw new java.util.concurrent.RejectedExecutionException("queue full");
        });
        when(jwtConfig.generateToken(any())).thenReturn("session-token");
        var registration = accountService.register(
                new AccountDTO(null, "ana", "password", 0, "private@example.com", 0), "192.0.2.1");
        assertEquals(200, registration.getStatusCode().value());
        assertEquals("session-token", registration.getBody());

        account = new Account(179L, "ana", "hash", 0, "private@example.com", false, null, 0, 0);
        when(accountRepository.findByEmail("private@example.com")).thenReturn(java.util.List.of(account));
        var existing = accountService.recoverPassword("private@example.com", "192.0.2.2");
        var unknown = accountService.recoverPassword("unknown@example.com", "192.0.2.2");
        assertEquals(200, existing.getStatusCode().value());
        assertEquals("Si el correo está registrado, recibirás un mensaje con el enlace para recuperar la contraseña", existing.getBody());
        assertEquals(existing, unknown);
        verifyNoInteractions(emailService);
    }

    @Test
    void registrationNormalizesAZeroIdReturnedByTheMapper() {
        AccountDTO input = new AccountDTO(0L, "ana", "password", 0, "ana@example.com", 0);
        Account mapped = new Account(0L, "ana", "password", 0, "ana@example.com", true, null, 0, 0);
        when(accountMapper.accountDTOToAccount(input)).thenReturn(mapped);

        assertEquals(200, accountService.register(input, "192.0.2.1").getStatusCode().value());

        var saved = org.mockito.ArgumentCaptor.forClass(Account.class);
        verify(accountRepository).save(saved.capture());
        assertNull(saved.getValue().getId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"password", "legacy-password", "áááááááááááááááááááááááááááááááááááááááá"})
    void registrationEncodesTheDtoPasswordBeforeSaving(String password) {
        AccountDTO input = new AccountDTO(null, "ana", password, 0, "ana@example.com", 0);
        Account mapped = new Account(null, "ana", password, 0, "ana@example.com", true, null, 0, 0);
        when(accountMapper.accountDTOToAccount(input)).thenReturn(mapped);

        assertEquals(200, accountService.register(input, "192.0.2.1").getStatusCode().value());

        var saved = org.mockito.ArgumentCaptor.forClass(Account.class);
        verify(accountRepository).save(saved.capture());
        assertEquals(true, realEncoder.matches(password, saved.getValue().getPassword()));
    }

    @Test
    void loginUnknownUserIsUnauthorized() {
        accountDTO = new AccountDTO(null, "NoExiste", "123", 0, null, 0);

        when(accountRepository.findByUsername(anyString())).thenReturn(Collections.emptyList());

        ResponseEntity<String> response = accountService.login(accountDTO, "192.0.2.1", null);

        assertEquals(401, response.getStatusCode().value());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void unknownAndDeletedUsersVerifyTheDummyHashOncePerLogin(boolean deleted) {
        var encoder = org.mockito.Mockito.mock(org.springframework.security.crypto.password.PasswordEncoder.class);
        when(encoder.encode(anyString())).thenReturn("hash-de-relleno");
        var service = new AccountService(accountRepository, accountMapper, jwtConfig, emailService, Runnable::run,
                encoder, java.time.Clock.systemUTC(),
                org.mockito.Mockito.mock(formula.bollo.repository.FantasyElectionRepository.class),
                org.mockito.Mockito.mock(CacheNotifier.class));
        if (deleted) {
            account.setUsername("ana");
            account.setPassword("hash-eliminado");
            account.setDeletedAt(java.time.LocalDateTime.now());
            when(accountRepository.findByUsername("ana")).thenReturn(java.util.List.of(account));
        }
        // Incluso si coincide el hash de relleno, nunca debe emitirse un token.
        when(encoder.matches("password", "hash-de-relleno")).thenReturn(true);
        var credentials = new AccountDTO(null, "ana", "password", 0, null, 0);

        var response = service.login(credentials, "192.0.2.1", null);

        assertEquals(401, response.getStatusCode().value());
        assertEquals("Las credenciales no son válidas", response.getBody());
        verify(encoder).matches("password", "hash-de-relleno");
        assertEquals(401, service.login(credentials, "192.0.2.2", null).getStatusCode().value());
        verify(encoder, org.mockito.Mockito.times(2)).matches("password", "hash-de-relleno");
        verify(encoder).encode(anyString());
        verifyNoInteractions(jwtConfig);
    }

    @Test
    void existingAccountCanStillLoginWithAThreeCharacterPassword() {
        accountDTO = new AccountDTO(1L, "Avantifer", "123", 1, "email@mail.com", 0);
        account = new Account(1L, "Avantifer", realEncoder.encode("123"), 1, "email@mail.com", true, null, 0, 0);

        when(accountRepository.findByUsername(anyString())).thenReturn(Arrays.asList(account));

        ResponseEntity<String> response = accountService.login(accountDTO, "192.0.2.1", null);

        assertEquals(200, response.getStatusCode().value());
    }

    @Test
    void registerNoPassword() {
        ResponseEntity<String> response = accountService.register(accountDTO, "192.0.2.1");

        assertEquals("La contraseña debe tener al menos 8 caracteres", response.getBody());
        assertEquals(400, response.getStatusCode().value());
    }

    @Test
    void registerUsernameExists() {
        accountDTO = new AccountDTO(1L, "Avantifer", "12345678", 1, "email@mail.com", 0);
        account = new Account(1L, "Avantifer", "123", 1, "email@mail.com", true, null, 0, 0);

        when(accountRepository.findByUsername(anyString())).thenReturn(Arrays.asList(account));

        ResponseEntity<String> response = accountService.register(accountDTO, "192.0.2.1");

        assertEquals("El usuario o el correo no están disponibles", response.getBody());
        assertEquals(409, response.getStatusCode().value());
    }

    @Test
    void registerEmailExists() {
        accountDTO = new AccountDTO(1L, "Avantifer", "12345678", 1, "email@mail.com", 0);
        account = new Account(2L, "Bubapu", "123", 1, "email@mail.com", true, null, 0, 0);

        when(accountRepository.findByUsername(anyString())).thenReturn(Collections.emptyList());
        when(accountRepository.findByEmail(anyString())).thenReturn(Arrays.asList(account));

        ResponseEntity<String> response = accountService.register(accountDTO, "192.0.2.1");

        assertEquals("El usuario o el correo no están disponibles", response.getBody());
        assertEquals(409, response.getStatusCode().value());
    }

    @Test
    void registerWithEightCharacterPasswordSucceeds() {
        accountDTO = new AccountDTO(1L, "Avantifer", "12345678", 1, "email@mail.com", 0);
        account = new Account(2L, "Bubapu", "123", 1, "email2@mail.com", true, null, 0, 0);

        when(accountRepository.findByUsername(anyString())).thenReturn(Collections.emptyList());
        when(accountRepository.findByEmail(anyString())).thenReturn(Collections.emptyList());

        ResponseEntity<String> response = accountService.register(accountDTO, "192.0.2.1");

        assertEquals(200, response.getStatusCode().value());
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "é"})
    void hundredCharacterPasswordIsAcceptedByRegistrationAndChange(String character) {
        String password = character.repeat(100);
        accountDTO = new AccountDTO(null, "ana", password, 0, "ana@example.com", 0);
        when(accountRepository.findByUsername("ana")).thenReturn(Collections.emptyList());
        when(accountRepository.findByEmail("ana@example.com")).thenReturn(Collections.emptyList());

        assertEquals(200, accountService.register(accountDTO, "192.0.2.1").getStatusCode().value());

        account = new Account(1L, "ana", realEncoder.encode("old"), 0, "ana@example.com", true, null, 0, 0);
        when(accountRepository.findByUsername("ana")).thenReturn(Arrays.asList(account));
        when(accountRepository.findByUsernameForUpdate("ana")).thenReturn(Arrays.asList(account));

        assertEquals(200, accountService.changePassword(() -> "ana", password, "old", "session", "192.0.2.1", null).getStatusCode().value());
        assertEquals(true, realEncoder.matches(password, account.getPassword()));
        verify(accountRepository).save(account);
    }

    @Test
    void registerIgnoresIdAndAdminSentByTheClient() {
        // Un id ajeno sobrescribiría otra cuenta y admin=1 daría permisos de administrador.
        accountDTO = new AccountDTO(35L, "Atacante", "12345678", 1, "atacante@mail.com", 0);

        when(accountRepository.findByUsername(anyString())).thenReturn(Collections.emptyList());
        when(accountRepository.findByEmail(anyString())).thenReturn(Collections.emptyList());

        accountService.register(accountDTO, "192.0.2.1");

        assertNull(accountDTO.getId());
        assertEquals(0, accountDTO.getAdmin());
        verify(accountMapper).accountDTOToAccount(accountDTO);
    }

    @Test
    void registerTokenContainsPersistedUserId() {
        AccountDTO input = new AccountDTO(99L, "ana", "password", 1, "ana@example.com", 0);
        Account pending = new Account(null, "ana", "hash", 0, "ana@example.com", true, null, 0, 0);
        Account persisted = new Account(42L, "ana", "hash", 0, "ana@example.com", true, null, 0, 0);
        AccountDTO persistedDTO = new AccountDTO(42L, "ana", "hash", 0, "ana@example.com", 0);
        JwtConfig realJwt = new JwtConfig();
        ReflectionTestUtils.setField(realJwt, "secret", "0123456789012345678901234567890123456789012345678901234567890123");
        AccountService service = new AccountService(accountRepository, accountMapper, realJwt, emailService, Runnable::run, formula.bollo.config.SecurityConfigurer.passwordEncoder(),
                java.time.Clock.systemUTC(), org.mockito.Mockito.mock(formula.bollo.repository.FantasyElectionRepository.class),
                org.mockito.Mockito.mock(formula.bollo.service.CacheNotifier.class));
        when(accountMapper.accountDTOToAccount(input)).thenAnswer(invocation -> {
            assertNull(input.getId());
            assertEquals(0, input.getAdmin());
            return pending;
        });
        when(accountRepository.save(pending)).thenReturn(persisted);
        when(accountMapper.accountToAccountDTO(persisted)).thenReturn(persistedDTO);

        ResponseEntity<String> response = service.register(input, "192.0.2.1");

        assertEquals(200, response.getStatusCode().value());
        assertEquals(42L, realJwt.extractAllClaims(response.getBody()).get("userId", Long.class));
        assertEquals(0, realJwt.extractAllClaims(response.getBody()).get("admin", Integer.class));
    }

    @Test
    void changePasswordUserNotFound() {
        when(accountRepository.findByUsername(anyString())).thenReturn(Arrays.asList());

        ResponseEntity<String> response = accountService.changePassword(() -> "Avantifer", "12345678", null, "recovery", "192.0.2.1", null);

        assertEquals(403, response.getStatusCode().value());
    }

    @Test
    void changePasswordGood() {
        account = new Account(2L, "Bubapu", realEncoder.encode("123"), 1, "email2@mail.com", true, null, 0, 0);

        when(accountRepository.findByUsername(anyString())).thenReturn(Arrays.asList(account));
        when(accountRepository.findByUsernameForUpdate(anyString())).thenReturn(Arrays.asList(account));

        ResponseEntity<String> response = accountService.changePassword(() -> "Avantifer", "12345678", "123", "session", "192.0.2.1", null);

        assertEquals(200, response.getStatusCode().value());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "session", "unknown", "Recovery", "recovery "})
    void onlyTheExactRecoveryPurposeCanOmitCurrentPassword(String purpose) {
        ResponseEntity<String> response = accountService.changePassword(() -> "ana", "new-password",
                null, purpose, "192.0.2.1", null);

        assertEquals(400, response.getStatusCode().value());
        verifyNoInteractions(accountRepository, accountMapper, jwtConfig);
    }

    @Test
    void recoverPasswordUserNotFound() {
        when(accountRepository.findByEmail(anyString())).thenReturn(Arrays.asList());

        ResponseEntity<String> response = accountService.recoverPassword("email@mail", "192.0.2.1");

        // No revela si el correo existe: misma respuesta, pero sin enviar nada.
        assertEquals(200, response.getStatusCode().value());
        verifyNoInteractions(emailService);
    }

    @Test
    void recoveryRejectsAnAccentedEmailBeforeLookingUpTheAccount() {
        ResponseEntity<String> response = accountService.recoverPassword(" ÚSER@example.com ", "192.0.2.1");

        assertEquals(400, response.getStatusCode().value());
        verifyNoInteractions(accountRepository, emailService);
    }

    @Test
    void recoverPasswordGood() {
        accountDTO = new AccountDTO(1L, "Avantifer", "123", 1, "email@mail.com", 0);
        account = new Account(1L, "Avantifer", "123", 1, "email@mail.com", true, null, 0, 0);

        when(accountRepository.findByEmail(anyString())).thenReturn(Arrays.asList(account));
        when(accountMapper.accountToAccountDTO(any())).thenReturn(accountDTO);

        ResponseEntity<String> response = accountService.recoverPassword("email@mail", "192.0.2.1");

        assertEquals(200, response.getStatusCode().value());
        // El enlace del correo caduca a los 30 minutos; su vigencia es independiente de la sesión.
        verify(jwtConfig).generateRecoveryToken(any());
    }

    @Test
    void recoverPasswordLinkUsesTheConfiguredFrontendUrl() {
        accountDTO = new AccountDTO(1L, "Avantifer", "123", 1, "email@mail.com", 0);
        account = new Account(1L, "Avantifer", "123", 1, "email@mail.com", true, null, 0, 0);
        ReflectionTestUtils.setField(accountService, "frontendUrl", "http://localhost:4200");

        when(accountRepository.findByEmail(anyString())).thenReturn(Arrays.asList(account));
        when(accountMapper.accountToAccountDTO(any())).thenReturn(accountDTO);
        when(jwtConfig.generateRecoveryToken(any())).thenReturn("tok");

        accountService.recoverPassword("email@mail", "192.0.2.1");

        verify(emailService).sendSimpleMessage(eq("email@mail.com"), anyString(),
                contains("http://localhost:4200/fantasy/recoverPassword/tok"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t", "        "})
    void invalidPasswordIsRejectedByRegistrationAndChange(String password) {
        AccountDTO input = new AccountDTO(null, "ana", password, 0, "ana@example.com", 0);
        assertEquals(400, accountService.register(input, "192.0.2.1").getStatusCode().value());
        assertEquals(400, accountService.changePassword(() -> "ana", password, null, "recovery", "192.0.2.1", null).getStatusCode().value());
        verifyNoInteractions(accountRepository, accountMapper, jwtConfig);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "abcdefghijklmnopqrstuvwxyz"})
    void invalidUsernameIsRejectedBeforePersistence(String username) {
        assertEquals(400, accountService.register(new AccountDTO(null, username, "password", 0, "ana@example.com", 0), "192.0.2.1").getStatusCode().value());
        verifyNoInteractions(accountRepository, accountMapper, jwtConfig);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "invalid", "ana@", "@example.com", "ana a@example.com", "ana..a@example.com", ".ana@example.com", "ana@-example.com"})
    void invalidEmailIsRejectedBeforePersistence(String email) {
        assertEquals(400, accountService.register(new AccountDTO(null, "ana", "password", 0, email, 0), "192.0.2.1").getStatusCode().value());
        verifyNoInteractions(accountRepository, accountMapper, jwtConfig);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a.b@sub.example.com", "a-b@x-y.com", "a.b.c@a--b.co.uk"})
    void validEmailIsAccepted(String email) {
        assertEquals(200, accountService.register(new AccountDTO(null, "ana", "password", 0, email, 0), "192.0.2.1")
                .getStatusCode().value());
        verify(accountRepository).save(any());
    }

    @ParameterizedTest
    @ExtendWith(OutputCaptureExtension.class)
    @CsvSource(value = {
            "failed HTTPS://other.example/secret | failed [redacted]",
            "failed other@example.com | failed [redacted]",
            "failed <a@b.com> | failed [redacted]",
            "https://other.example/secret a@b.com <c@d.com> http://another.example/token | [redacted] [redacted] [redacted] [redacted]",
            "failed a@b@c | failed [redacted]",
            "failed $1\\path | failed $1\\path",
            "failed x:HTTPS://h/p | failed [redacted]"
    }, delimiter = '|')
    void recoveryEmailFailureRedactsUrlsAndEmails(String detail, String expected, CapturedOutput output) {
        failRecoveryEmail(detail);

        assertTrue(output.getAll().contains("causa=IllegalStateException: " + expected + System.lineSeparator()));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void recoveryEmailFailureWithoutAnAtSignFinishesQuickly(CapturedOutput output) {
        String detail = "x".repeat(50_000);

        assertTimeout(java.time.Duration.ofSeconds(2), () -> failRecoveryEmail(detail));

        assertTrue(output.getAll().contains("causa=IllegalStateException: " + detail + System.lineSeparator()));
    }

    private void failRecoveryEmail(String detail) {
        accountDTO = new AccountDTO(1L, "ana", "hash", 0, "ana@example.com", 0);
        account = new Account(1L, "ana", "hash", 0, "ana@example.com", true, null, 0, 0);
        when(accountRepository.findByEmail("ana@example.com")).thenReturn(Arrays.asList(account));
        when(accountMapper.accountToAccountDTO(account)).thenReturn(accountDTO);
        when(jwtConfig.generateRecoveryToken(accountDTO)).thenReturn("recovery-token");
        when(emailService.sendSimpleMessage(anyString(), anyString(), anyString()))
                .thenReturn(new IllegalStateException(detail));

        assertEquals(200, accountService.recoverPassword("ana@example.com", "192.0.2.1").getStatusCode().value());
        verify(emailService).sendSimpleMessage(eq("ana@example.com"), anyString(), anyString());
    }

    @Test
    void emailLongerThanEntityColumnIsRejected() {
        String email = "a".repeat(90) + "@example.com";
        assertEquals(400, accountService.register(new AccountDTO(null, "ana", "password", 0, email, 0), "192.0.2.1").getStatusCode().value());
        verifyNoInteractions(accountRepository, accountMapper, jwtConfig);
    }

    @Test
    void entityLengthBoundariesAreAccepted() {
        String email = "a".repeat(64) + "@" + "b".repeat(31) + ".com";
        assertEquals(100, email.length());
        AccountDTO input = new AccountDTO(null, "a".repeat(25), "password", 0, email, 0);
        assertEquals(200, accountService.register(input, "192.0.2.1").getStatusCode().value());
        verify(accountRepository).save(any());
    }

    @Test
    void oneCharacterPasswordIsRejectedForRegistration() {
        assertEquals(400, accountService.register(new AccountDTO(null, "ana", "x", 0, "ana@example.com", 0), "192.0.2.1").getStatusCode().value());
        verifyNoInteractions(accountRepository, accountMapper, jwtConfig);
    }

    @Test
    void threeCharacterPasswordIsRejectedForRegistration() {
        ResponseEntity<String> response = accountService.register(
                new AccountDTO(null, "ana", "abc", 0, "ana@example.com", 0), "192.0.2.1");

        assertEquals(400, response.getStatusCode().value());
        assertEquals("La contraseña debe tener al menos 8 caracteres", response.getBody());
        verifyNoInteractions(accountRepository, accountMapper, jwtConfig);
    }

    @Test
    void sevenCharacterPasswordIsRejectedForChange() {
        ResponseEntity<String> response = accountService.changePassword(() -> "ana", "1234567", null, "recovery", "192.0.2.1", null);

        assertEquals(400, response.getStatusCode().value());
        assertEquals("La contraseña debe tener al menos 8 caracteres", response.getBody());
        verifyNoInteractions(accountRepository, accountMapper, jwtConfig);
    }

    @Test
    void concurrentUniqueConstraintViolationReturnsConflict() {
        Account pending = new Account();
        when(accountMapper.accountDTOToAccount(any())).thenReturn(pending);
        when(accountRepository.save(pending)).thenThrow(new DataIntegrityViolationException("duplicate"));
        assertEquals(409, accountService.register(new AccountDTO(null, "ana", "password", 0, "ana@example.com", 0), "192.0.2.1").getStatusCode().value());
        verifyNoInteractions(jwtConfig);
    }

    @Test
    void recoveryNormalizesTheEmailBeforeLookingItUp() {
        assertEquals(200, accountService.recoverPassword(" ANA@EXAMPLE.COM ", "ip").getStatusCode().value());
        verify(accountRepository).findByEmail("ana@example.com");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void recoveryResponseAndLimitsAreUniformAndEmailIsNotLogged(CapturedOutput output) {
        AccountDTO found = new AccountDTO(1L, "private@example.com", "hash", 0, "private@example.com", 0);
        Account entity = new Account(1L, "private@example.com", "hash", 0, "private@example.com", true, null, 0, 0);
        when(accountRepository.findByEmail("private@example.com")).thenReturn(Arrays.asList(entity));
        when(accountMapper.accountToAccountDTO(entity)).thenReturn(found);
        ResponseEntity<String> known = null;
        ResponseEntity<String> unknown = null;
        for (int i = 0; i < 3; i++) {
            known = accountService.recoverPassword("private@example.com", "ip");
            unknown = accountService.recoverPassword("missing@example.com", "ip");
            assertEquals(known.getStatusCode(), unknown.getStatusCode());
            assertEquals(known.getBody(), unknown.getBody());
        }
        known = accountService.recoverPassword("private@example.com", "ip");
        unknown = accountService.recoverPassword("missing@example.com", "ip");
        assertEquals(429, known.getStatusCode().value());
        assertEquals(known.getStatusCode(), unknown.getStatusCode());
        assertEquals(known.getBody(), unknown.getBody());
        assertFalse(output.getAll().contains("private@example.com"));
        assertFalse(output.getAll().contains("missing@example.com"));
    }
}
