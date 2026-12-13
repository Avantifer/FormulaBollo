package formula.bollo.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.Executor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.bind.annotation.RequestMethod;

import formula.bollo.controller.*;
import formula.bollo.entity.Account;
import formula.bollo.mapper.ResultMapper;
import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.model.AccountDTO;
import formula.bollo.repository.*;
import formula.bollo.service.*;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.DispatcherType;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;

// El contexto y sus mocks se comparten y se reinician en cada test: con la ejecución en paralelo del proyecto unos tests borrarían los mocks de otros.
@Execution(ExecutionMode.SAME_THREAD)
@SpringJUnitConfig(JwtHttpSecurityTest.Config.class)
@WebAppConfiguration
@TestPropertySource(properties = {
        "jwt.secret=0123456789012345678901234567890123456789012345678901234567890123",
        "app.allowed-origins=https://formulabollo.es,http://localhost:4200"})
class JwtHttpSecurityTest {
    @Test
    void electionStatusIsPublicWithoutBearerAuthentication() throws Exception {
        mvc.perform(get("/fantasy/electionStatus"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .json("{\"enabled\":false}"));
    }

    @Autowired WebApplicationContext context;
    @Autowired JwtConfig jwt;
    @Autowired AccountRepository repository;
    @Autowired AccountMapper mapper;
    @Autowired AccountService service;
    @Autowired EmailService email;
    @Autowired ResultService results;
    @Autowired FantasyClasificationService fantasyClasification;
    @Autowired FantasyPriceService fantasyPrices;
    @Autowired FantasyElectionService fantasyElection;
    @Autowired RaceCloseService raceClose;
    MockMvc mvc;
    Account user;
    Account admin;
    @Autowired PasswordEncoder encoder;
    @Autowired Executor recoveryMailExecutor;

    @Test
    void onePasswordEncoderBeanMatchesLegacyHashesIncludingLongPasswords() {
        assertEquals(1, context.getBeansOfType(PasswordEncoder.class).size());
        BCryptPasswordEncoder legacyEncoder = new BCryptPasswordEncoder();
        assertTrue(encoder.matches("legacy-password", legacyEncoder.encode("legacy-password")));
        assertTrue(encoder.matches("a".repeat(100), legacyEncoder.encode("a".repeat(72))));
    }

    @BeforeEach
    void setup() {
        reset(repository, email, results, fantasyClasification, fantasyPrices, fantasyElection, raceClose, recoveryMailExecutor);
        doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; })
                .when(recoveryMailExecutor).execute(any());
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(service, "configureAttemptLimits",
                "PT15M", 10, 30, 3, 20, 10, 50, 10);
        user = new Account(1L, "ana", encoder.encode("old"), 0, "ana@example.com", true, null, 0, 0);
        admin = new Account(2L, "admin", encoder.encode("old"), 1, "admin@example.com", true, null, 0, 0);
        // La misma entidad mutable permite leer el hash guardado después del cambio real.
        when(repository.findByUsername("ana")).thenAnswer(i -> List.of(user));
        when(repository.findByUsername("admin")).thenAnswer(i -> List.of(admin));
        when(repository.findByUsernameForUpdate(anyString())).thenAnswer(i -> repository.findByUsername(i.getArgument(0)));
        when(repository.findByEmail("ana@example.com")).thenReturn(List.of(user));
        when(repository.findById(1L)).thenReturn(Optional.of(user));
        when(repository.save(any(Account.class))).thenAnswer(i -> i.getArgument(0));
        when(repository.incrementTokenVersion(anyString())).thenAnswer(i -> {
            List<Account> accounts = repository.findByUsername(i.getArgument(0));
            accounts.forEach(account -> account.setTokenVersion(account.getTokenVersion() + 1));
            return accounts.size();
        });
        when(repository.incrementTokenVersionIfCurrent(anyString(), anyInt())).thenAnswer(i -> {
            List<Account> accounts = repository.findByUsername(i.getArgument(0));
            if (accounts.isEmpty() || accounts.getFirst().getTokenVersion() != i.<Integer>getArgument(1)) return 0;
            Account account = accounts.getFirst();
            account.setTokenVersion(account.getTokenVersion() + 1);
            return 1;
        });
        when(raceClose.reopenRace(anyInt())).thenReturn(ResponseEntity.ok("ok"));
        when(fantasyElection.saveFantasyElection(any(), anyString())).thenReturn(ResponseEntity.ok("ok"));
        when(raceClose.closeRace(any(), nullable(String.class))).thenReturn(ResponseEntity.ok("ok"));
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    String session(Account account) { return jwt.generateToken(mapper.accountToAccountDTO(account)); }
    String recovery(Account account) { return jwt.generateRecoveryToken(mapper.accountToAccountDTO(account)); }

    String confirmation(Account account) { return jwt.generateConfirmationToken(mapper.accountToAccountDTO(account)); }

    @Test
    void exchangedRecoveryTokenCannotBeExchangedAgainOrChangeTokenVersion() throws Exception {
        String exchanged = mvc.perform(route("POST", "/account/exchangeRecovery")
                .content("{\"token\":\"" + recovery(user) + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        int version = user.getTokenVersion();

        var response = mvc.perform(route("POST", "/account/exchangeRecovery")
                .content("{\"token\":\"" + exchanged + "\"}"))
                .andReturn().getResponse();

        assertAll(
                () -> assertEquals(400, response.getStatus()),
                () -> assertEquals("El enlace no es válido o ha caducado",
                        response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)),
                () -> assertEquals(version, user.getTokenVersion()),
                () -> verify(repository, times(1)).incrementTokenVersionIfCurrent(anyString(), anyInt()),
                () -> verify(repository, never()).incrementTokenVersion(anyString()));
        mvc.perform(change(exchanged).content("{\"password\":\"new-password\"}"))
                .andExpect(status().isOk());
        assertTrue(encoder.matches("new-password", user.getPassword()));
    }

    @Test
    void recoveryExchangeRevokesTheLinkAndSessionAndAllowsOnePasswordChange() throws Exception {
        String original = recovery(user);
        String session = session(user);
        String exchanged = mvc.perform(route("POST", "/account/exchangeRecovery")
                .content("{\"token\":\"" + original + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        Claims claims = jwt.extractAllClaims(exchanged);
        assertEquals("recovery", claims.get("purpose"));
        assertEquals(1, claims.get("tv", Integer.class));
        assertEquals(900000L, claims.getExpiration().getTime() - claims.getIssuedAt().getTime());
        mvc.perform(change(original)).andExpect(status().isUnauthorized());
        mvc.perform(route("POST", "/account/exchangeRecovery").content("{\"token\":\"" + original + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string("El enlace no es válido o ha caducado"));
        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + session))
                .andExpect(status().isUnauthorized());
        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + exchanged))
                .andExpect(status().isUnauthorized());
        mvc.perform(route("POST", "/account/logout").header("Authorization", "Bearer " + exchanged))
                .andExpect(status().isUnauthorized());
        mvc.perform(change(exchanged).content("{\"password\":\"new-password\"}"))
                .andExpect(status().isOk());
        assertTrue(encoder.matches("new-password", user.getPassword()));
        mvc.perform(change(exchanged)).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"malformed", "expired", "session", "confirm", "changedPassword", "deleted",
            "unknown", "otherAccount", "signature", "version", "missingVersion", "missingSubject", "missingExpiration"})
    void invalidRecoveryExchangeReturnsTheSameBadRequest(String invalid) throws Exception {
        String token = recovery(user);
        var claims = new HashMap<String, Object>(jwt.extractAllClaims(token));
        switch (invalid) {
            case "malformed" -> token = "invalid";
            case "session" -> token = session(user);
            case "confirm" -> token = confirmation(user);
            case "changedPassword" -> user.setPassword(encoder.encode("changed"));
            case "deleted" -> user.setDeletedAt(java.time.LocalDateTime.now());
            case "unknown" -> claims.put("sub", "unknown");
            // A valid signature does not make another subject's credential fingerprint valid.
            case "otherAccount" -> claims.put("sub", admin.getUsername());
            case "expired" -> claims.put("exp", java.util.Date.from(java.time.Instant.now().minusSeconds(1)));
            case "version" -> claims.put("tv", 1);
            case "missingVersion" -> claims.remove("tv");
            case "missingSubject" -> claims.remove("sub");
            case "missingExpiration" -> claims.remove("exp");
        }
        if (!Set.of("malformed", "session", "confirm", "changedPassword", "deleted").contains(invalid)) {
            token = Jwts.builder().claims(claims).signWith("signature".equals(invalid)
                    ? io.jsonwebtoken.security.Keys.hmacShaKeyFor("x".repeat(64).getBytes(java.nio.charset.StandardCharsets.UTF_8))
                    : jwt.getKey()).compact();
        }
        mvc.perform(route("POST", "/account/exchangeRecovery").content("{\"token\":\"" + token + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string("El enlace no es válido o ha caducado"));
        assertEquals(0, user.getTokenVersion());
        verify(repository, never()).save(any());
    }

    @Test
    void everyWriteMappingHasAnExplicitRoleAndAdminWritesRejectAnonymousAndUsers() throws Exception {
        Map<String, String> roles = Map.ofEntries(
                Map.entry("POST /account/login", "public"),
                Map.entry("POST /account/register", "public"),
                Map.entry("POST /account/recoverPassword", "public"),
                Map.entry("POST /account/confirmEmail", "public"),
                Map.entry("POST /account/exchangeRecovery", "public"),
                Map.entry("POST /results/totalPerSpecificDrivers", "public"),
                Map.entry("POST /account/changePassword", "session"),
                Map.entry("POST /account/logout", "session"),
                Map.entry("POST /account/resendConfirmation", "session"),
                Map.entry("DELETE /account/me", "session"),
                Map.entry("POST /fantasy/saveFantasyElection", "session"),
                Map.entry("POST /cache/update", "admin"),
                Map.entry("PUT /fantasy/adminPrices", "admin"),
                Map.entry("PUT /races/close", "admin"),
                Map.entry("PUT /races/save", "admin"),
                Map.entry("PUT /sprints/save", "admin"),
                Map.entry("DELETE /sprints/delete", "admin"),
                Map.entry("DELETE /results/delete", "admin"),
                Map.entry("PUT /penalties/save", "admin"));
        RequestMappingHandlerMapping mapping = context.getBean(RequestMappingHandlerMapping.class);
        Set<String> discovered = new HashSet<>();
        Set<Class<?>> mappedControllers = new HashSet<>();
        for (var entry : mapping.getHandlerMethods().entrySet()) {
            if (!entry.getValue().getBeanType().getPackageName().equals("formula.bollo.controller")) continue;
            mappedControllers.add(entry.getValue().getBeanType());
            assertFalse(entry.getKey().getMethodsCondition().isEmpty(), "Classify unrestricted HTTP methods explicitly");
            for (RequestMethod method : entry.getKey().getMethodsCondition().getMethods()) {
                if (method == RequestMethod.GET) continue;
                for (String path : entry.getKey().getPatternValues()) {
                    String key = method.name() + " " + path;
                    discovered.add(key);
                    assertTrue(roles.containsKey(key), "Unclassified write route: " + key);
                    if ("admin".equals(roles.get(key))) {
                        mvc.perform(route(method.name(), path).content("{}"))
                                .andExpect(status().isUnauthorized());
                        mvc.perform(route(method.name(), path).content("{}")
                                .header("Authorization", "Bearer " + session(user)))
                                .andExpect(status().isForbidden());
                    }
                }
            }
        }
        assertEquals(roles.keySet(), discovered, "Remove stale classifications and classify new write mappings");

        // A newly added controller must not escape the matrix by being absent from this test context.
        var scanner = new org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new org.springframework.core.type.filter.AnnotationTypeFilter(
                org.springframework.web.bind.annotation.RestController.class));
        for (var definition : scanner.findCandidateComponents("formula.bollo.controller")) {
            Class<?> type = Class.forName(definition.getBeanClassName());
            if (!type.getProtectionDomain().getCodeSource().getLocation().equals(
                    AccountController.class.getProtectionDomain().getCodeSource().getLocation())) continue;
            boolean writes = java.util.Arrays.stream(type.getMethods()).anyMatch(method -> {
                var request = org.springframework.core.annotation.AnnotatedElementUtils.findMergedAnnotation(
                        method, org.springframework.web.bind.annotation.RequestMapping.class);
                return request != null && (request.method().length == 0 || java.util.Arrays.stream(request.method())
                        .anyMatch(verb -> verb != RequestMethod.GET));
            });
            if (writes) assertTrue(mappedControllers.contains(type), "Write controller missing from HTTP matrix: " + type.getName());
        }
    }

    @Test
    void deviceTokenCannotBeUsedAsASessionOrRecoveryBearer() throws Exception {
        String token = jwt.generateDeviceToken(mapper.accountToAccountDTO(user));
        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mvc.perform(change(token)).andExpect(status().isUnauthorized());
        verify(repository, never()).save(any());
    }

    @Test
    void loginExposesDeviceTokenToTheAllowedFrontendOrigin() throws Exception {
        mvc.perform(route("POST", "/account/login").header("Origin", "https://formulabollo.es")
                .content("{\"username\":\"ana\",\"password\":\"old\",\"admin\":0}"))
                .andExpect(status().isOk())
                .andExpect(header().exists(JwtConfig.DEVICE_TOKEN_HEADER))
                .andExpect(header().string("Access-Control-Expose-Headers", JwtConfig.DEVICE_TOKEN_HEADER + ", X-Results-Version"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"changePassword", "deleteMe"})
    void sensitiveActionsFromANewIpWorkWithADeviceDuringAccountDelay(String action) throws Exception {
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(service, "configureAttemptLimits",
                "PT15M", 10, 30, 3, 20, 10, 2, 10);
        Object limiter = org.springframework.test.util.ReflectionTestUtils.getField(service, "attemptLimiter");
        org.springframework.test.util.ReflectionTestUtils.setField(limiter, "ticker", (java.util.function.LongSupplier) () -> 0L);
        String device = jwt.generateDeviceToken(mapper.accountToAccountDTO(user));
        String session = session(user);
        for (int i = 0; i < 2; i++) {
            String ip = "attack-" + i;
            mvc.perform(route("POST", "/account/login").with(request -> { request.setRemoteAddr(ip); return request; })
                    .content("{\"username\":\"ana\",\"password\":\"wrong\",\"admin\":0}"))
                    .andExpect(status().isUnauthorized());
        }
        var request = "changePassword".equals(action)
                ? route("POST", "/account/changePassword").content("{\"password\":\"new-password\",\"currentPassword\":\"old\"}")
                : route("DELETE", "/account/me").content("{\"currentPassword\":\"old\"}");
        request.header("Authorization", "Bearer " + session)
                .with(http -> { http.setRemoteAddr("new-ip"); return http; });
        mvc.perform(request).andExpect(status().isTooManyRequests());
        var response = mvc.perform(request.header(JwtConfig.DEVICE_TOKEN_HEADER, device))
                .andExpect(status().isOk()).andReturn().getResponse();
        if ("changePassword".equals(action)) {
            assertTrue(jwt.isValidDeviceToken(response.getHeader(JwtConfig.DEVICE_TOKEN_HEADER), mapper.accountToAccountDTO(user)));
            assertFalse(jwt.isValidDeviceToken(device, mapper.accountToAccountDTO(user)));
        } else {
            assertNull(response.getHeader(JwtConfig.DEVICE_TOKEN_HEADER));
            assertNotNull(user.getDeletedAt());
        }
    }

    @Test
    void registrationCreatesUnconfirmedAccountAndSendsConfirmationLink() throws Exception {
        String token = mvc.perform(route("POST", "/account/register")
                .content("{\"username\":\"new\",\"password\":\"secret123\",\"email\":\"new@example.com\",\"admin\":0}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals("session", jwt.extractAllClaims(token).get("purpose"));
        ArgumentCaptor<Account> saved = ArgumentCaptor.forClass(Account.class);
        verify(repository).save(saved.capture());
        assertFalse(saved.getValue().isEmailConfirmed());
        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(email).sendSimpleMessage(eq("new@example.com"), eq("Confirma tu correo"), message.capture());
        String linkToken = message.getValue().split("fantasy/confirmEmail/")[1].trim();
        assertEquals("new", jwt.extractConfirmationUsername(linkToken, mapper.accountToAccountDTO(saved.getValue())));
    }

    @ParameterizedTest
    @ValueSource(strings = {"smtpThrows", "smtpReturnsFailure", "queueFull"})
    void registrationStillReturnsSessionAndCreatesAccountWhenMailFails(String failure) throws Exception {
        if (failure.equals("queueFull")) {
            doThrow(new java.util.concurrent.RejectedExecutionException()).when(recoveryMailExecutor).execute(any());
        } else if (failure.equals("smtpThrows")) {
            when(email.sendSimpleMessage(any(), any(), any())).thenThrow(new IllegalStateException("SMTP"));
        } else {
            when(email.sendSimpleMessage(any(), any(), any())).thenReturn(new IllegalStateException("SMTP"));
        }
        String token = mvc.perform(route("POST", "/account/register")
                .content("{\"username\":\"new\",\"password\":\"secret123\",\"email\":\"new@example.com\",\"admin\":0}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals("session", jwt.extractAllClaims(token).get("purpose"));
        verify(repository).save(argThat(account -> !account.isEmailConfirmed()));
    }

    @Test
    void registrationSchedulesMailWithoutWaitingForDelivery() throws Exception {
        doNothing().when(recoveryMailExecutor).execute(any());
        mvc.perform(route("POST", "/account/register")
                .content("{\"username\":\"new\",\"password\":\"secret123\",\"email\":\"new@example.com\",\"admin\":0}"))
                .andExpect(status().isOk());
        ArgumentCaptor<Runnable> work = ArgumentCaptor.forClass(Runnable.class);
        verify(recoveryMailExecutor).execute(work.capture());
        verifyNoInteractions(email);
        work.getValue().run();
        verify(email).sendSimpleMessage(eq("new@example.com"), eq("Confirma tu correo"), anyString());
    }

    @Test
    void publicConfirmationIsIdempotentAndDoesNotCreateSession() throws Exception {
        user.setEmailConfirmed(false);
        String token = confirmation(user);
        for (int i = 0; i < 2; i++) {
            mvc.perform(route("POST", "/account/confirmEmail").content("{\"token\":\"" + token + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string("Correo confirmado"));
            assertTrue(user.isEmailConfirmed());
        }
        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"malformed", "expired", "session", "recovery", "changedPassword", "deleted", "missing"})
    void invalidConfirmationReturnsGeneric400(String invalid) throws Exception {
        user.setEmailConfirmed(false);
        String token = confirmation(user);
        switch (invalid) {
            case "malformed" -> token = "invalid";
            case "session" -> token = session(user);
            case "recovery" -> token = recovery(user);
            case "expired" -> {
                Map<String, Object> claims = new HashMap<>(jwt.extractAllClaims(token));
                claims.put("exp", java.util.Date.from(java.time.Instant.now().minusSeconds(1)));
                token = Jwts.builder().claims(claims).signWith(jwt.getKey()).compact();
            }
            case "changedPassword" -> user.setPassword(encoder.encode("changed"));
            case "deleted" -> user.setDeletedAt(java.time.LocalDateTime.now());
            case "missing" -> when(repository.findByUsername("ana")).thenReturn(List.of());
        }
        mvc.perform(route("POST", "/account/confirmEmail").content("{\"token\":\"" + token + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string("El enlace no es válido o ha caducado"));
        assertFalse(user.isEmailConfirmed());
        verify(repository, never()).save(any());
    }

    @Test
    void resendUsesMailboxIpLimitAndConfirmedAccountsSendNothing() throws Exception {
        user.setEmailConfirmed(false);
        when(repository.claimConfirmationResend(user.getId())).thenReturn(1);
        String token = session(user);
        for (int i = 0; i < 3; i++) {
            mvc.perform(route("POST", "/account/resendConfirmation").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());
        }
        mvc.perform(route("POST", "/account/resendConfirmation").header("Authorization", "Bearer " + token))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        verify(email, times(3)).sendSimpleMessage(eq("ana@example.com"), eq("Confirma tu correo"), anyString());
        user.setEmailConfirmed(true);
        clearInvocations(email);
        mvc.perform(route("POST", "/account/resendConfirmation").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        verifyNoInteractions(email);
    }

    @ParameterizedTest
    @ValueSource(strings = {"anonymous", "recovery"})
    void onlySessionCanReadMeOrResendConfirmation(String purpose) throws Exception {
        String token = purpose.equals("recovery") ? recovery(user) : "";
        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mvc.perform(route("POST", "/account/resendConfirmation").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void normalSessionReadsOnlyItsPublicAccountStatus(boolean confirmed) throws Exception {
        user.setEmailConfirmed(confirmed);
        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + session(user)))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .json("{\"username\":\"ana\",\"emailConfirmed\":" + confirmed + "}", org.springframework.test.json.JsonCompareMode.STRICT));
        mvc.perform(route("GET", "/account/security-probe").header("Authorization", "Bearer " + session(user)))
                .andExpect(status().isForbidden());
    }

    @Test
    void logoutRevokesTheSessionToken() throws Exception {
        String token = session(user);
        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        mvc.perform(route("POST", "/account/logout").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void logoutRevokesAllExistingSessionsButAllowsANewLogin() throws Exception {
        String firstSession = session(user);
        // Otra caducidad garantiza un token distinto incluso si se emiten en el mismo segundo.
        String secondSession = jwt.generateToken(mapper.accountToAccountDTO(user), JwtConfig.JWT_TOKEN_VALIDITY - 1);
        assertNotEquals(firstSession, secondSession);
        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + firstSession))
                .andExpect(status().isOk());
        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + secondSession))
                .andExpect(status().isOk());

        mvc.perform(route("POST", "/account/logout").header("Authorization", "Bearer " + firstSession))
                .andExpect(status().isOk());

        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + firstSession))
                .andExpect(status().isUnauthorized());
        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + secondSession))
                .andExpect(status().isUnauthorized());

        String newSession = mvc.perform(route("POST", "/account/login")
                .content("{\"username\":\"ana\",\"password\":\"old\",\"admin\":0}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + newSession))
                .andExpect(status().isOk());
    }

    @Test
    void logoutRevokesRecoveryButPreservesPendingConfirmationLinks() throws Exception {
        user.setEmailConfirmed(false);
        String recoveryToken = recovery(user);
        String confirmationToken = confirmation(user);
        mvc.perform(route("POST", "/account/logout").header("Authorization", "Bearer " + session(user)))
                .andExpect(status().isOk());
        mvc.perform(route("POST", "/account/confirmEmail").content("{\"token\":\"" + confirmationToken + "\"}"))
                .andExpect(status().isOk());
        mvc.perform(change(recoveryToken)).andExpect(status().isUnauthorized());
    }

    @Test
    void logoutRequiresASessionToken() throws Exception {
        String sessionToken = session(user);
        mvc.perform(route("POST", "/account/logout")).andExpect(status().isUnauthorized());
        mvc.perform(route("POST", "/account/logout").header("Authorization", "Bearer " + recovery(user)))
                .andExpect(status().isUnauthorized());
        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + sessionToken))
                .andExpect(status().isOk());
    }

    @Test
    void legacySessionWithoutVersionWorksOnlyUntilLogout() throws Exception {
        Map<String, Object> claims = new HashMap<>(jwt.extractAllClaims(session(user)));
        claims.remove("tv");
        String legacy = Jwts.builder().claims(claims).signWith(jwt.getKey()).compact();
        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + legacy))
                .andExpect(status().isOk());
        mvc.perform(route("POST", "/account/logout").header("Authorization", "Bearer " + legacy))
                .andExpect(status().isOk());
        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + legacy))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void normalSessionCanDeleteWithJsonBodyAndOldTokensStopWorking() throws Exception {
        String oldSession = session(user);
        String oldRecovery = recovery(user);
        String oldConfirmation = confirmation(user);
        String oldHash = user.getPassword();
        mvc.perform(route("DELETE", "/account/me").header("Authorization", "Bearer " + oldSession)
                .content("{\"currentPassword\":\"old\"}"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string("Cuenta eliminada"));
        assertEquals("~1", user.getUsername());
        assertEquals("~1@deleted_account.invalid", user.getEmail());
        assertNotEquals(oldHash, user.getPassword());
        assertFalse(encoder.matches("old", user.getPassword()));
        assertEquals(0, user.getAdmin());
        assertFalse(user.isEmailConfirmed());
        assertEquals(java.time.LocalDateTime.of(2026, 12, 1, 12, 0), user.getDeletedAt());
        verify(repository).save(user);
        mvc.perform(route("GET", "/account/me").header("Authorization", "Bearer " + oldSession))
                .andExpect(status().isUnauthorized());
        mvc.perform(change(oldRecovery)).andExpect(status().isUnauthorized());
        mvc.perform(route("POST", "/account/confirmEmail").content("{\"token\":\"" + oldConfirmation + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void deletionRequiresSessionAndOtherAccountDeletesStillRequireAdmin() throws Exception {
        mvc.perform(route("DELETE", "/account/me").content("{\"currentPassword\":\"old\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(route("DELETE", "/account/me").header("Authorization", "Bearer " + recovery(user))
                .content("{\"currentPassword\":\"old\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(route("DELETE", "/account/security-probe").header("Authorization", "Bearer " + session(user)))
                .andExpect(status().isForbidden());
        mvc.perform(route("DELETE", "/account/security-probe").header("Authorization", "Bearer " + session(admin)))
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"currentPassword\":null}", "{\"currentPassword\":\"\"}", "{\"currentPassword\":\"   \"}", "{\"currentPassword\":\"wrong\"}"})
    void deletionRejectsMissingOrWrongPasswordWithoutChangingAccount(String body) throws Exception {
        String hash = user.getPassword();
        mvc.perform(route("DELETE", "/account/me").header("Authorization", "Bearer " + session(user)).content(body))
                .andExpect(status().isBadRequest());
        assertEquals("ana", user.getUsername());
        assertEquals(hash, user.getPassword());
        assertNull(user.getDeletedAt());
        verify(repository, never()).save(any());
    }

    @Test
    void deletionSharesLoginAttemptLimiterAndReturns429() throws Exception {
        String token = session(user);
        for (int i = 0; i < 10; i++) {
            mvc.perform(route("DELETE", "/account/me").header("Authorization", "Bearer " + token)
                    .content("{\"currentPassword\":\"wrong\"}"))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(route("DELETE", "/account/me").header("Authorization", "Bearer " + token)
                .content("{\"currentPassword\":\"old\"}"))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        mvc.perform(route("POST", "/account/login").content("{\"username\":\"ana\",\"password\":\"old\",\"admin\":0}"))
                .andExpect(status().isTooManyRequests());
        verify(repository, never()).save(any());
    }

    @Test
    void administratorsCannotDeleteTheirOwnAccount() throws Exception {
        mvc.perform(route("DELETE", "/account/me").header("Authorization", "Bearer " + session(admin))
                .content("{\"currentPassword\":\"old\"}"))
                .andExpect(status().isForbidden())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string("Las cuentas de administrador no se pueden eliminar desde aquí"));
        assertEquals("admin", admin.getUsername());
        verify(repository, never()).save(any());
    }

    MockHttpServletRequestBuilder route(String method, String path) {
        return request(HttpMethod.valueOf(method), path).servletPath(path)
                .param("raceId", "1").param("id", "1")
                .contentType("application/json").content(path.equals("/races/close") ? "{}" : "[]");
    }

    MockHttpServletRequestBuilder change(String token) {
        return route("POST", "/account/changePassword").header("Authorization", "Bearer " + token)
                .content("{\"password\":\"new-password\",\"currentPassword\":\"old\"}");
    }

    @Test
    void obsoleteAdminRoutesAreAbsentAndRaceCloseRemainsRouted() throws Exception {
        String authorization = "Bearer " + session(admin);
        assertAll(
                () -> mvc.perform(route("POST", "/fantasy/saveDriverTeamPoints").header("Authorization", authorization))
                        .andExpect(status().isNotFound()),
                () -> mvc.perform(route("POST", "/fantasy/saveDriverTeamPrices").header("Authorization", authorization))
                        .andExpect(status().isNotFound()),
                () -> mvc.perform(route("PUT", "/results/save").header("Authorization", authorization))
                        .andExpect(status().isNotFound()),
                () -> mvc.perform(route("PUT", "/races/close").header("Authorization", authorization))
                        .andExpect(status().isOk()));
        verify(raceClose).closeRace(any(), nullable(String.class));
    }

    @ParameterizedTest
    @CsvSource({"DELETE,/results/delete", "POST,/cache/update", "GET,/account/security-probe",
            "PUT,/races/close"})
    void adminMatrix(String method, String path) throws Exception {
        mvc.perform(route(method, path)).andExpect(status().isUnauthorized());
        mvc.perform(route(method, path).header("Authorization", "Bearer " + session(user)))
                .andExpect(status().isForbidden());
        mvc.perform(route(method, path).header("Authorization", "Bearer " + session(admin)))
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"anonymous", "user", "recovery"})
    void raceCloseRejectsEveryNonAdminIdentity(String identity) throws Exception {
        var request = route("PUT", "/races/close").content("{\"race\":{\"id\":1},\"results\":[]}");
        if (identity.equals("user")) request.header("Authorization", "Bearer " + session(user));
        if (identity.equals("recovery")) request.header("Authorization", "Bearer " + recovery(admin));
        mvc.perform(request).andExpect(status().is(identity.equals("user") ? 403 : 401));
        verifyNoInteractions(results, fantasyClasification, fantasyPrices, fantasyElection, raceClose);
    }

    @ParameterizedTest
    @CsvSource({"GET,anonymous", "GET,user", "GET,admin", "PUT,anonymous", "PUT,user", "PUT,admin"})
    void fantasyAdminPricesRequiresAdminForBothVerbs(String method, String identity) throws Exception {
        var request = route(method, "/fantasy/adminPrices")
                .content("{\"drivers\":[{\"id\":1,\"price\":6000000}],\"teams\":[]}");
        if (!identity.equals("anonymous")) {
            request.header("Authorization", "Bearer " + session(identity.equals("admin") ? admin : user));
        }
        mvc.perform(request).andExpect(status().is(identity.equals("anonymous") ? 401 : identity.equals("user") ? 403 : 200));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:4200", "https://formulabollo.es"})
    void anonymousProtectedRequestIncludesCorsHeader(String origin) throws Exception {
        mvc.perform(route("GET", "/fantasy/fantasyElection").header("Origin", origin))
                .andExpect(status().isUnauthorized())
                .andExpect(header().stringValues("Access-Control-Allow-Origin", origin));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:4200", "https://formulabollo.es"})
    void normalUserOnAdminRouteIncludesCorsHeader(String origin) throws Exception {
        mvc.perform(route("PUT", "/races/close").header("Origin", origin)
                .header("Authorization", "Bearer " + session(user)))
                .andExpect(status().isForbidden())
                .andExpect(header().stringValues("Access-Control-Allow-Origin", origin));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:4200", "https://formulabollo.es"})
    void allowedOriginCanPreflightAdminPutRoute(String origin) throws Exception {
        mvc.perform(options("/races/close").servletPath("/races/close")
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "PUT")
                .header("Access-Control-Request-Headers", "Authorization, Content-Type"))
                .andExpect(status().isOk())
                .andExpect(header().stringValues("Access-Control-Allow-Origin", origin))
                .andExpect(header().string("Access-Control-Allow-Methods", org.hamcrest.Matchers.containsString("PUT")))
                .andExpect(header().string("Access-Control-Allow-Headers", org.hamcrest.Matchers.containsString("Authorization")))
                .andExpect(header().string("Access-Control-Allow-Headers", org.hamcrest.Matchers.containsString("Content-Type")))
                .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
    }

    @Test
    void foreignOriginCannotPreflightAdminPutRoute() throws Exception {
        mvc.perform(options("/races/close").servletPath("/races/close")
                .header("Origin", "https://foreign.example")
                .header("Access-Control-Request-Method", "PUT")
                .header("Access-Control-Request-Headers", "Authorization, Content-Type"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:4200", "https://formulabollo.es"})
    void mvcResponsesIncludeSingleCorsHeader(String origin) throws Exception {
        mvc.perform(route("GET", "/drivers/teamHistory").param("driverName", "Driver With Spaces")
                .header("Origin", origin))
                .andExpect(status().isOk())
                .andExpect(header().stringValues("Access-Control-Allow-Origin", origin));
        mvc.perform(route("POST", "/account/login").content("{").header("Origin", origin))
                .andExpect(status().isBadRequest())
                .andExpect(header().stringValues("Access-Control-Allow-Origin", origin));
    }

    @Test
    void fantasyElectionRequiresAuthentication() throws Exception {
        mvc.perform(route("GET", "/fantasy/fantasyElection").param("userId", "999"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(fantasyClasification, fantasyPrices, fantasyElection);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/account/anything", "/account/security-probe", "/fantasy/adminPrices", "/fantasy/fantasyElection"})
    void anonymousHeadIsRejectedExactlyLikeGet(String path) throws Exception {
        mvc.perform(route("GET", path)).andExpect(status().isUnauthorized());
        mvc.perform(route("HEAD", path)).andExpect(status().isUnauthorized());
        verifyNoInteractions(fantasyClasification, fantasyPrices, fantasyElection);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/account/anything", "/account/security-probe", "/fantasy/adminPrices"})
    void nonAdminHeadIsForbiddenExactlyLikeGet(String path) throws Exception {
        mvc.perform(route("GET", path).header("Authorization", "Bearer " + session(user)))
                .andExpect(status().isForbidden());
        mvc.perform(route("HEAD", path).header("Authorization", "Bearer " + session(user)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(fantasyClasification, fantasyPrices, fantasyElection);
    }

    @Test
    void sessionHeadCanReadItsOwnFantasyElection() throws Exception {
        mvc.perform(route("HEAD", "/fantasy/fantasyElection").header("Authorization", "Bearer " + session(user)))
                .andExpect(status().isOk());
        verify(fantasyElection).getFantasyElection(1, "ana");
    }

    @Test
    void driverTeamHistoryIsPublicWithOrWithoutRealSessionTokens() throws Exception {
        mvc.perform(route("GET", "/drivers/teamHistory").param("driverName", "Driver With Spaces"))
                .andExpect(status().isOk());
        for (Account account : List.of(user, admin)) {
            mvc.perform(route("GET", "/drivers/teamHistory").param("driverName", "Driver With Spaces")
                    .header("Authorization", "Bearer " + session(account))).andExpect(status().isOk());
        }
    }

    @Test
    void fantasyElectionAcceptsSessionWithoutClientUserId() throws Exception {
        mvc.perform(route("GET", "/fantasy/fantasyElection")
                .header("Authorization", "Bearer " + session(user)))
                .andExpect(status().isOk());
        verify(fantasyElection).getFantasyElection(1, "ana");
        verifyNoMoreInteractions(fantasyElection);
    }

    @Test
    void fantasyElectionIgnoresClientUserId() throws Exception {
        mvc.perform(route("GET", "/fantasy/fantasyElection").param("userId", "999")
                .header("Authorization", "Bearer " + session(user)))
                .andExpect(status().isOk());
        verify(fantasyElection).getFantasyElection(1, "ana");
        verifyNoMoreInteractions(fantasyElection);
    }

    @Test
    void passwordRequiresAuthenticationAndJson() throws Exception {
        mvc.perform(route("POST", "/account/changePassword").content("{\"password\":\"new\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(route("POST", "/account/changePassword").header("Authorization", "Bearer " + session(user))
                .content(""))
                .andExpect(status().isBadRequest());
        verify(repository, never()).save(any());
    }

    @Test
    void principalOwnsPasswordChange() throws Exception {
        String adminHash = admin.getPassword();
        // Aunque el cuerpo nombre a otra cuenta, solo cambia la del token.
        String otherAccount = admin.getUsername();
        String newValue = "new-password";
        mvc.perform(change(session(user))
                .content("{\"password\":\"" + newValue + "\",\"currentPassword\":\"old\",\"username\":\"" + otherAccount + "\"}"))
                .andExpect(status().isOk());
        assertTrue(encoder.matches("new-password", user.getPassword()));
        assertEquals(adminHash, admin.getPassword());
        verify(repository).save(user);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"currentPassword\":null}", "{\"currentPassword\":\"\"}", "{\"currentPassword\":\"   \"}"})
    void sessionPasswordChangeRequiresNonBlankCurrentPassword(String fields) throws Exception {
        String oldHash = user.getPassword();
        String body = fields.equals("{}") ? "{\"password\":\"new-password\"}"
                : "{\"password\":\"new-password\"," + fields.substring(1);
        mvc.perform(change(session(user)).content(body)).andExpect(status().isBadRequest());
        assertEquals(oldHash, user.getPassword());
        verify(repository, never()).save(any());
    }

    @Test
    void wrongCurrentPasswordReturns400AndKeepsTheSessionUsable() throws Exception {
        String token = session(user);
        String oldHash = user.getPassword();
        mvc.perform(change(token).content("{\"password\":\"new-password\",\"currentPassword\":\"wrong\"}"))
                .andExpect(status().isBadRequest());
        assertEquals(oldHash, user.getPassword());
        verify(repository, never()).save(any());
        mvc.perform(route("GET", "/fantasy/fantasyElection").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void wrongCurrentPasswordsAndLoginFailuresShareTheAccountIpLimiter() throws Exception {
        String token = session(user);
        String ip = "192.0.2.199";
        for (int i = 0; i < 9; i++) {
            mvc.perform(change(token).with(request -> { request.setRemoteAddr(ip); return request; })
                    .content("{\"password\":\"new-password\",\"currentPassword\":\"wrong\"}"))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(route("POST", "/account/login").with(request -> { request.setRemoteAddr(ip); return request; })
                .content("{\"username\":\"ana\",\"password\":\"wrong\",\"admin\":0}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(change(token).with(request -> { request.setRemoteAddr(ip); return request; }))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        verify(repository, never()).save(any());
        // Otra IP conserva la posibilidad de cambiarla con la contraseña correcta.
        mvc.perform(change(token).with(request -> { request.setRemoteAddr("192.0.2.200"); return request; }))
                .andExpect(status().isOk());
        assertTrue(encoder.matches("new-password", user.getPassword()));
    }

    @Test
    void recoveryTokenChangesPasswordWithoutCurrentPassword() throws Exception {
        mvc.perform(change(recovery(user)).content("{\"password\":\"new-password\"}"))
                .andExpect(status().isOk());
        assertTrue(encoder.matches("new-password", user.getPassword()));
        verify(repository).save(user);
    }

    @ParameterizedTest
    @CsvSource({"DELETE,/results/delete", "POST,/cache/update", "GET,/account/security-probe",
            "POST,/fantasy/saveFantasyElection", "PUT,/races/close"})
    void recoveryCannotAuthenticateElsewhere(String method, String path) throws Exception {
        mvc.perform(route(method, path).content("{}")
                .header("Authorization", "Bearer " + recovery(admin))).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @CsvSource({"session", "recovery"})
    void passwordChangeRevokesBothKindsOfToken(String purpose) throws Exception {
        String oldSession = session(admin);
        String oldRecovery = recovery(admin);
        mvc.perform(route("POST", "/cache/update").header("Authorization", "Bearer " + oldSession))
                .andExpect(status().isOk());
        mvc.perform(change(purpose.equals("session") ? oldSession : oldRecovery)).andExpect(status().isOk());
        assertTrue(encoder.matches("new-password", admin.getPassword()));
        mvc.perform(route("POST", "/cache/update").header("Authorization", "Bearer " + oldSession))
                .andExpect(status().isUnauthorized());
        mvc.perform(change(oldSession)).andExpect(status().isUnauthorized());
        mvc.perform(change(oldRecovery)).andExpect(status().isUnauthorized());
        mvc.perform(route("POST", "/cache/update").header("Authorization", "Bearer " + session(admin)))
                .andExpect(status().isOk());
        verify(repository, times(1)).save(admin);
    }

    @Test
    void missingCredentialFingerprintIsRejected() throws Exception {
        // Claims es inmutable: se copia y se quita la huella para emular un token antiguo bien firmado.
        Map<String, Object> claims = new HashMap<>(jwt.extractAllClaims(session(admin)));
        claims.remove("credentialFingerprint");
        String legacy = Jwts.builder().claims(claims).signWith(jwt.getKey()).compact();
        mvc.perform(route("POST", "/cache/update").header("Authorization", "Bearer " + legacy))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void authoritiesComeFromCurrentAccountNotClaims() throws Exception {
        AccountDTO forgedRole = mapper.accountToAccountDTO(user);
        forgedRole.setAdmin(1);
        mvc.perform(route("POST", "/cache/update").header("Authorization", "Bearer " + jwt.generateToken(forgedRole)))
                .andExpect(status().isForbidden());
    }

    @Test
    void publicRoutesRemainAccessibleAndIssuedTokensHaveCorrectClaims() throws Exception {
        String login = mvc.perform(route("POST", "/account/login")
                .content("{\"username\":\"ana\",\"password\":\"old\",\"admin\":0}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals("session", jwt.extractAllClaims(login).get("purpose"));
        mvc.perform(route("POST", "/account/register")
                .content("{\"username\":\"new\",\"password\":\"secret123\",\"email\":\"new@example.com\",\"admin\":0}"))
                .andExpect(status().isOk());
        mvc.perform(route("POST", "/results/totalPerSpecificDrivers").param("season", "1"))
                .andExpect(status().isOk());
        mvc.perform(route("POST", "/account/recoverPassword").content("{\"email\":\"ana@example.com\"}"))
                .andExpect(status().isOk());
        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(email).sendSimpleMessage(eq("ana@example.com"), anyString(), message.capture());
        String token = message.getValue().split("fantasy/recoverPassword/")[1].trim();
        Claims claims = jwt.extractAllClaims(token);
        assertEquals("recovery", claims.get("purpose"));
        assertEquals(30 * 60 * 1000L, claims.getExpiration().getTime() - claims.getIssuedAt().getTime());
        assertTrue(claims.get("credentialFingerprint", String.class).matches("[0-9a-f]{16}"));
        mvc.perform(change(token)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "é"})
    void longPasswordsWorkThroughRegistrationLoginAndChange(String character) throws Exception {
        String password = character.repeat(100);
        mvc.perform(route("POST", "/account/register").characterEncoding("UTF-8")
                .content("{\"username\":\"new\",\"password\":\"" + password
                        + "\",\"email\":\"new@example.com\",\"admin\":0}"))
                .andExpect(status().isOk());
        ArgumentCaptor<Account> saved = ArgumentCaptor.forClass(Account.class);
        verify(repository).save(saved.capture());
        Account registered = saved.getValue();
        assertTrue(encoder.matches(password, registered.getPassword()));
        when(repository.findByUsername("new")).thenReturn(List.of(registered));
        mvc.perform(route("POST", "/account/login").characterEncoding("UTF-8")
                .content("{\"username\":\"new\",\"password\":\"" + password + "\",\"admin\":0}"))
                .andExpect(status().isOk());

        String changedPassword = "changed-" + password;
        mvc.perform(change(session(user)).characterEncoding("UTF-8")
                .content("{\"password\":\"" + changedPassword + "\",\"currentPassword\":\"old\"}"))
                .andExpect(status().isOk());
        assertTrue(encoder.matches(changedPassword, user.getPassword()));
        mvc.perform(route("POST", "/account/login").characterEncoding("UTF-8")
                .content("{\"username\":\"ana\",\"password\":\"" + changedPassword + "\",\"admin\":0}"))
                .andExpect(status().isOk());
    }

    @Test
    void anonymousProtectedRequestReturnsUnauthorized() throws Exception {
        mvc.perform(route("GET", "/fantasy/fantasyElection"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(fantasyClasification, fantasyPrices, fantasyElection);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "malformed", "expired", "subject", "expiration", "unknown", "claimType"})
    void invalidTokensRemainUnauthenticated(String invalid) throws Exception {
        String token = invalid;
        if ("expired".equals(invalid)) {
            token = jwt.generateToken(mapper.accountToAccountDTO(user), -1);
        } else if (List.of("subject", "expiration", "unknown", "claimType").contains(invalid)) {
            Map<String, Object> claims = new HashMap<>(jwt.extractAllClaims(session(user)));
            switch (invalid) {
                case "subject" -> claims.remove("sub");
                case "expiration" -> claims.remove("exp");
                case "unknown" -> claims.put("sub", "missing");
                case "claimType" -> claims.put("purpose", List.of("session"));
            }
            token = Jwts.builder().claims(claims).signWith(jwt.getKey()).compact();
        }

        mvc.perform(route("GET", "/fantasy/fantasyElection").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(fantasyClasification, fantasyPrices, fantasyElection);
    }

    @Test
    void sessionRevokedByPasswordChangeReturnsUnauthorized() throws Exception {
        String token = session(user);
        mvc.perform(change(token)).andExpect(status().isOk());
        assertTrue(encoder.matches("new-password", user.getPassword()));
        verify(repository).save(user);

        mvc.perform(route("GET", "/fantasy/fantasyElection")
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(fantasyClasification, fantasyPrices, fantasyElection);
    }

    @Test
    void accountLookupResourceFailurePropagates() {
        String token = session(user);
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("Database unavailable");
        when(repository.findByUsername("ana")).thenThrow(failure);

        assertSame(failure, assertThrows(DataAccessResourceFailureException.class,
                () -> mvc.perform(route("GET", "/fantasy/fantasyElection")
                        .header("Authorization", "Bearer " + token))));
        verify(repository).findByUsername("ana");
        verifyNoInteractions(fantasyClasification, fantasyPrices, fantasyElection);
    }

    @Test
    void accountLookupTransactionFailurePropagates() {
        String token = session(user);
        CannotCreateTransactionException failure = new CannotCreateTransactionException("Cannot connect to database");
        when(repository.findByUsername("ana")).thenThrow(failure);

        assertSame(failure, assertThrows(CannotCreateTransactionException.class,
                () -> mvc.perform(route("GET", "/fantasy/fantasyElection")
                        .header("Authorization", "Bearer " + token))));
        verify(repository).findByUsername("ana");
        verifyNoInteractions(fantasyClasification, fantasyPrices, fantasyElection);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:4200", "https://formulabollo.es"})
    void anonymousPostErrorDispatchIsNotRejectedBySecurity(String origin) throws Exception {
        mvc.perform(route("POST", "/error").header("Origin", origin).with(request -> {
            request.setDispatcherType(DispatcherType.ERROR);
            return request;
        })).andExpect(result -> {
            int responseStatus = result.getResponse().getStatus();
            assertNotEquals(401, responseStatus);
            assertNotEquals(403, responseStatus);
        }).andExpect(header().stringValues("Access-Control-Allow-Origin", origin));
    }

    @org.springframework.web.bind.annotation.RestController
    static class AccountSecurityProbe {
        @org.springframework.web.bind.annotation.GetMapping("/account/security-probe")
        String probe() { return "ok"; }
        @org.springframework.web.bind.annotation.DeleteMapping("/account/security-probe")
        String deleteProbe() { return "ok"; }
    }

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfigurer.class, JwtRequestFilter.class, JwtConfig.class, CorsConfig.class, AccountService.class, AccountController.class, AccountSecurityProbe.class})
    static class Config {
        @Bean jakarta.persistence.EntityManager entityManager() { return mock(jakarta.persistence.EntityManager.class); }
        @Bean java.time.Clock clock() { return java.time.Clock.fixed(java.time.Instant.parse("2026-12-01T12:00:00Z"), java.time.ZoneOffset.UTC); }
        @Bean FantasyElectionRepository elections() { return mock(FantasyElectionRepository.class); }
        @Bean CacheNotifier notifier() { return mock(CacheNotifier.class); }
        @Bean Executor recoveryMailExecutor() { return mock(Executor.class); }
        @Bean AccountRepository repository() { return mock(AccountRepository.class); }
        @Bean AccountMapper mapper() { return Mappers.getMapper(AccountMapper.class); }
        @Bean EmailService email() { return mock(EmailService.class); }
        @Bean ResultService results() { return mock(ResultService.class); }
        @Bean FantasyClasificationService fantasyClasification() { return mock(FantasyClasificationService.class); }
        @Bean FantasyPriceService fantasyPrices() { return mock(FantasyPriceService.class); }
        @Bean FantasyElectionService fantasyElection() { return mock(FantasyElectionService.class); }
        @Bean UserDetailsService users(AccountRepository repository) {
            return new MyUserDetailsService(repository);
        }
        @Bean ResultController resultController(ResultService service, RaceCloseService raceClose) {
            var seasons = mock(formula.bollo.repository.SeasonRepository.class);
            when(seasons.findByNumber(1)).thenReturn(new formula.bollo.entity.Season());
            return new ResultController(mock(ResultRepository.class), mock(ResultMapper.class), service,
                    new formula.bollo.controller.StatisticsRequestValidator(seasons,
                            mock(formula.bollo.repository.DriverRepository.class)), raceClose,
                    mock(formula.bollo.service.ResultsVersionService.class));
        }
        @Bean RaceCloseService raceClose() { return mock(RaceCloseService.class); }
        @Bean RaceController raceController() {
            return new RaceController(mock(RaceRepository.class), mock(formula.bollo.mapper.RaceMapper.class), mock(RaceService.class));
        }
        @Bean SprintController sprintController() {
            return new SprintController(mock(SprintRepository.class), mock(formula.bollo.mapper.SprintMapper.class), mock(SprintService.class));
        }
        @Bean PenaltyController penaltyController() {
            return new PenaltyController(mock(PenaltyRepository.class), mock(formula.bollo.mapper.PenaltyMapper.class), mock(PenaltyService.class));
        }
        @Bean RaceCloseController raceCloseController(RaceCloseService service) {
            return new RaceCloseController(service);
        }
        @Bean CacheController cacheController() {
            return new CacheController(mock(CacheService.class), mock(CacheNotifier.class));
        }
        @Bean DriverController driverController() {
            return new DriverController(mock(DriverRepository.class), mock(DriverMapper.class), mock(DriverService.class));
        }
        @Bean FantasyController fantasyController(FantasyClasificationService service, FantasyPriceService fantasyPrices,
                FantasyElectionService fantasyElection) {
            return new FantasyController(service, fantasyPrices, fantasyElection,
                    mock(formula.bollo.controller.StatisticsRequestValidator.class));
        }
    }
}
