package formula.bollo.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import formula.bollo.config.JwtConfig;
import formula.bollo.controller.AccountController;
import formula.bollo.entity.Account;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.repository.AccountRepository;

class AccountAttemptLimiterTest {
    private final AtomicLong time = new AtomicLong();
    private final AccountAttemptLimiter limiter = AccountAttemptLimiter.withDefaults(time::get);
    private final Supplier<ResponseEntity<String>> badCredentials = () -> ResponseEntity.status(401).body("invalid");

    private void delayAccount() {
        for (int i = 0; i < 50; i++) limiter.login("ana", "attack-" + i, null, () -> false, badCredentials);
    }

    @Test
    void deviceBypassDoesNotReserveTheNormalAccountSlot() {
        delayAccount();
        time.addAndGet(Duration.ofSeconds(1).toNanos());
        assertEquals(200, limiter.login("ana", "device-ip", "device", () -> true,
                () -> ResponseEntity.ok("token")).getStatusCode().value());
        assertEquals(200, limiter.login("ana", "normal-ip", null, () -> fail("Sin dispositivo"),
                () -> ResponseEntity.ok("token")).getStatusCode().value());
    }

    @Test
    void deviceBudgetIsPerTokenAndExhaustionFallsBackToNormalDelay() {
        delayAccount();
        for (int i = 0; i < 10; i++) {
            assertEquals(401, limiter.login("ana", "device-" + i, "device", () -> true, badCredentials)
                    .getStatusCode().value());
        }
        assertEquals(429, limiter.login("ana", "exhausted", "device", () -> true, badCredentials).getStatusCode().value());
        assertEquals(401, limiter.login("ana", "another", "another-device", () -> true, badCredentials).getStatusCode().value());
        time.addAndGet(Duration.ofSeconds(60).toNanos());
        assertEquals(401, limiter.login("ana", "normal-slot", "device", () -> true, badCredentials).getStatusCode().value());
        assertEquals(429, limiter.login("ana", "reserved", null, () -> fail("Sin token"), badCredentials).getStatusCode().value());
        time.addAndGet(Duration.ofMinutes(15).toNanos());
        delayAccount();
        assertEquals(401, limiter.login("ana", "new-window", "device", () -> true, badCredentials).getStatusCode().value());
    }

    @Test
    void successfulLoginToAnotherAccountDoesNotResetTheDeviceBudget() {
        delayAccount();
        for (int i = 0; i < 10; i++) {
            assertEquals(401, limiter.login("ana", "device-" + i, "device", () -> true, badCredentials)
                    .getStatusCode().value());
        }
        assertEquals(200, limiter.login("other", "other-ip", "device", () -> false,
                () -> ResponseEntity.ok("token")).getStatusCode().value());
        assertEquals(429, limiter.login("ana", "new-ip", "device", () -> true,
                () -> fail("El presupuesto agotado debe impedir autenticar")).getStatusCode().value());
    }

    @Test
    void successfulLoginResetsThePresentedDeviceBudget() {
        delayAccount();
        for (int i = 0; i < 9; i++) limiter.login("ana", "bad-" + i, "device", () -> true, badCredentials);
        assertEquals(200, limiter.login("ana", "good", "device", () -> true, () -> ResponseEntity.ok("token")).getStatusCode().value());
        for (int i = 0; i < 10; i++) {
            assertEquals(401, limiter.login("ana", "after-" + i, "device", () -> true, badCredentials).getStatusCode().value());
        }
        assertEquals(429, limiter.login("ana", "exhausted", "device", () -> true, badCredentials).getStatusCode().value());
    }

    @Test
    void deviceVerificationOnlyRunsForAnUntrustedIpOfADelayedAccount() {
        java.util.function.BooleanSupplier verify = () -> fail("No se debe consultar la cuenta");
        assertEquals(200, limiter.login("ana", "trusted", "device", verify, () -> ResponseEntity.ok("token")).getStatusCode().value());
        delayAccount();
        for (int i = 0; i < 10; i++) {
            assertEquals(401, limiter.login("ana", "trusted", "device", verify, badCredentials).getStatusCode().value());
        }
        assertEquals(429, limiter.login("ana", "trusted", "device", verify, badCredentials).getStatusCode().value());
        for (int i = 0; i < 30; i++) limiter.login("other-" + i, "blocked-ip", "device", verify, badCredentials);
        assertEquals(429, limiter.login("ana", "blocked-ip", "device", verify, badCredentials).getStatusCode().value());
        assertEquals(429, limiter.login("ana", "missing", null, verify, badCredentials).getStatusCode().value());
        assertEquals(429, limiter.login("ana", "invalid", "bad", () -> false, badCredentials).getStatusCode().value());
    }

    @Test
    void deviceFailuresStillCountTowardsBothIpLimits() {
        delayAccount();
        for (int i = 0; i < 10; i++) {
            assertEquals(401, limiter.login("ana", "one-ip", "device", () -> true, badCredentials).getStatusCode().value());
        }
        assertEquals("900", limiter.login("ana", "one-ip", "fresh-device", () -> fail("Límite cuenta e IP"), badCredentials)
                .getHeaders().getFirst("Retry-After"));
        for (int i = 0; i < 20; i++) limiter.login("other-" + i, "one-ip", null, () -> false, badCredentials);
        assertEquals(429, limiter.login("new-account", "one-ip", "device", () -> fail("Límite IP"), badCredentials).getStatusCode().value());
    }

    @Test
    void concurrentRequestsClaimTheDeviceBudgetBeforeAuthentication() throws Exception {
        delayAccount();
        var start = new CountDownLatch(1);
        var entered = new CountDownLatch(10);
        var rejected = new CountDownLatch(30);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(40)) {
            var tasks = new ArrayList<Future<ResponseEntity<String>>>();
            try {
                for (int i = 0; i < 40; i++) {
                    // Un lock distinto por IP permite que todas lleguen antes de terminar el BCrypt.
                    String ip = Character.toString((char) ('A' + i));
                    tasks.add(executor.submit(() -> {
                        assertTrue(start.await(5, TimeUnit.SECONDS));
                        var response = limiter.login("ana", ip, "device", () -> true, () -> {
                            entered.countDown();
                            try { assertTrue(release.await(5, TimeUnit.SECONDS)); }
                            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
                            return badCredentials.get();
                        });
                        if (response.getStatusCode().value() == 429) rejected.countDown();
                        return response;
                    }));
                }
                start.countDown();
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                assertTrue(rejected.await(3, TimeUnit.SECONDS), "El presupuesto se reclama antes de autenticar");
            } finally { release.countDown(); }
            int accepted = 0;
            for (var task : tasks) {
                int status = task.get(5, TimeUnit.SECONDS).getStatusCode().value();
                if (status == 401) accepted++;
                else assertEquals(429, status);
            }
            assertEquals(10, accepted);
        }
    }

    @Test
    void fiftyFailuresAcrossIpsDelayOnlyTheNormalizedAccountForOneSecond() {
        for (int i = 0; i < 50; i++) {
            assertEquals(401, limiter.login(" Ana ", "ip" + i, null, () -> false, badCredentials).getStatusCode().value());
        }
        ResponseEntity<String> blocked = limiter.login("ANA", "new-ip", null, () -> false, () -> {
            fail("No autenticar durante el retardo de la cuenta");
            return ResponseEntity.ok("token");
        });
        assertEquals(429, blocked.getStatusCode().value());
        assertEquals("1", blocked.getHeaders().getFirst("Retry-After"));
        assertEquals(200, limiter.login("other", "new-ip", null, () -> false, () -> ResponseEntity.ok("token")).getStatusCode().value());

        time.addAndGet(Duration.ofSeconds(1).toNanos());
        assertEquals(200, limiter.login("ana", "new-ip", null, () -> false, () -> ResponseEntity.ok("token")).getStatusCode().value());
    }

    @ParameterizedTest
    @ValueSource(strings = {" USER4 ", "úser4", "u\u0301ser4", "üSÉR4", "ußer4"})
    void loginCounterUsesMariaDbGeneralCiUsernameEquivalence(String spelling) {
        for (int i = 0; i < 10; i++) {
            assertEquals(401, limiter.login("user4", "ip1", null, () -> false, badCredentials).getStatusCode().value());
        }
        assertEquals(429, limiter.login(spelling, "ip1", null, () -> false, () -> fail("Alias del mismo usuario"))
                .getStatusCode().value());
        assertEquals(401, limiter.login(spelling, "ip2", null, () -> false, badCredentials).getStatusCode().value());
    }

    @Test
    void accountWideDelayAlsoUsesAccentInsensitiveUsernameKeys() {
        for (int i = 0; i < 50; i++) {
            assertEquals(401, limiter.login("user4", "ip" + i, null, () -> false, badCredentials).getStatusCode().value());
        }
        var blocked = limiter.login(" ÚSER4 ", "new-ip", null, () -> false, () -> fail("Misma cuenta desde otra IP"));
        assertEquals(429, blocked.getStatusCode().value());
        assertEquals("1", blocked.getHeaders().getFirst("Retry-After"));
    }

    @Test
    void recoveryEmailCountersDoNotFoldAccentsOrSharpS() {
        for (String email : new String[] {"user@example.com", "úser@example.com", "ußer@example.com"}) {
            for (int i = 0; i < 3; i++) assertNull(limiter.recovery(email, "ip1"));
            assertEquals(429, limiter.recovery(email, "ip1").getStatusCode().value());
        }
    }

    @Test
    void progressiveDelayDoublesAfterEachFailureAndCapsAtSixtySecondsWithoutSleeping() {
        var progressive = new AccountAttemptLimiter(Duration.ofMinutes(15), 10, 30, 3, 20, 10, 2, 10, time::get);
        assertEquals(401, progressive.login("ana", "first", null, () -> false, badCredentials).getStatusCode().value());
        assertEquals(401, progressive.login("ana", "second", null, () -> false, badCredentials).getStatusCode().value());
        int[] seconds = {1, 2, 4, 8, 16, 32, 60, 60};
        for (int i = 0; i < seconds.length; i++) {
            String ip = "next-" + i;
            var blocked = assertTimeoutPreemptively(Duration.ofMillis(500),
                    () -> progressive.login("ana", ip, null, () -> false, () -> fail("Durante el retardo no se autentica")));
            assertEquals(429, blocked.getStatusCode().value());
            assertEquals(Integer.toString(seconds[i]), blocked.getHeaders().getFirst("Retry-After"));
            time.addAndGet(Duration.ofSeconds(seconds[i]).minusNanos(1).toNanos());
            assertEquals("1", progressive.login("ana", ip, null, () -> false, badCredentials).getHeaders().getFirst("Retry-After"));
            time.incrementAndGet();
            assertEquals(401, progressive.login("ana", ip, null, () -> false, badCredentials).getStatusCode().value());
        }
    }

    @Test
    void delayRetryAfterRoundsUpFractionalSeconds() {
        var progressive = new AccountAttemptLimiter(Duration.ofMinutes(15), 10, 30, 3, 20, 10, 2, 10, time::get);
        progressive.login("ana", "ip1", null, () -> false, badCredentials);
        progressive.login("ana", "ip2", null, () -> false, badCredentials);
        time.addAndGet(Duration.ofSeconds(1).toNanos());
        assertEquals(401, progressive.login("ana", "ip3", null, () -> false, badCredentials).getStatusCode().value());
        time.addAndGet(Duration.ofMillis(1).toNanos());
        assertEquals("2", progressive.login("ana", "ip4", null, () -> false, badCredentials).getHeaders().getFirst("Retry-After"));
        time.addAndGet(Duration.ofMillis(999).toNanos());
        assertEquals("1", progressive.login("ana", "ip4", null, () -> false, badCredentials).getHeaders().getFirst("Retry-After"));
    }

    @Test
    void exactlyOneCrossIpAttemptClaimsTheExpiredDelayBeforeAuthenticationFinishes() throws Exception {
        var progressive = new AccountAttemptLimiter(Duration.ofMinutes(15), 10, 30, 3, 20, 10, 2, 10, time::get);
        progressive.login("ana", "first", null, () -> false, badCredentials);
        progressive.login("ana", "second", null, () -> false, badCredentials);
        time.addAndGet(Duration.ofSeconds(1).toNanos());
        var start = new CountDownLatch(1);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var rejected = new CountDownLatch(7);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        try (var executor = Executors.newFixedThreadPool(8)) {
            var tasks = new ArrayList<Future<ResponseEntity<String>>>();
            try {
                for (int i = 0; i < 8; i++) {
                    String ip = "contender-" + i;
                    tasks.add(executor.submit(() -> {
                        assertTrue(start.await(5, TimeUnit.SECONDS));
                        var response = progressive.login("ana", ip, null, () -> false, () -> {
                            calls.incrementAndGet();
                            entered.countDown();
                            try { assertTrue(release.await(5, TimeUnit.SECONDS)); }
                            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
                            return badCredentials.get();
                        });
                        if (response.getStatusCode().value() == 429) rejected.countDown();
                        return response;
                    }));
                }
                start.countDown();
                assertTrue(entered.await(2, TimeUnit.SECONDS), "Una petición debe entrar al cumplirse el segundo");
                assertTrue(rejected.await(2, TimeUnit.SECONDS), "Las otras siete deben ver el slot reservado");
            } finally { release.countDown(); }
            int accepted = 0;
            for (var task : tasks) {
                var response = task.get(5, TimeUnit.SECONDS);
                if (response.getStatusCode().value() == 401) accepted++;
                else assertEquals(429, response.getStatusCode().value());
            }
            assertEquals(1, accepted);
            assertEquals(1, calls.get());
        }
    }

    @ParameterizedTest
    @CsvSource({"2591999999999999,200", "2592000000000000,429", "2678400000000000,429"})
    void successfulIpIsTrustedForExactlyThirtyDaysOfInjectedTime(long ageNanos, int expectedStatus) {
        assertEquals(200, limiter.login("úser4", "owner-ip", null, () -> false, () -> ResponseEntity.ok("token")).getStatusCode().value());
        time.set(ageNanos);
        for (int i = 0; i < 50; i++) {
            assertEquals(401, limiter.login("user4", "attacker-" + i, null, () -> false, badCredentials).getStatusCode().value());
        }
        var response = limiter.login("USER4", "owner-ip", null, () -> false, () -> ResponseEntity.ok("owner-token"));
        assertEquals(expectedStatus, response.getStatusCode().value());
        assertEquals(429, limiter.login("user4", "unknown-ip", null, () -> false, badCredentials).getStatusCode().value());
    }

    @Test
    void trustIsScopedToTheAccount() {
        limiter.login("ana", "owner-ip", null, () -> false, () -> ResponseEntity.ok("token"));
        for (int i = 0; i < 50; i++) limiter.login("other", "attacker-" + i, null, () -> false, badCredentials);
        assertEquals(429, limiter.login("other", "owner-ip", null, () -> false, () -> fail("La confianza no pasa a otra cuenta"))
                .getStatusCode().value());
    }

    @Test
    void trustedIpStillCannotBypassTheAccountIpFailureLimitDuringAnAttack() {
        limiter.login("ana", "owner-ip", null, () -> false, () -> ResponseEntity.ok("token"));
        for (int i = 0; i < 50; i++) limiter.login("ana", "attacker-" + i, null, () -> false, badCredentials);
        for (int i = 0; i < 10; i++) {
            assertEquals(401, limiter.login("ana", "owner-ip", null, () -> false, badCredentials).getStatusCode().value());
        }
        assertEquals(429, limiter.login("ana", "owner-ip", null, () -> false, () -> ResponseEntity.ok("token")).getStatusCode().value());
    }

    @Test
    void trustedIpStillCannotBypassTheGlobalIpFailureLimit() {
        limiter.login("owner", "owner-ip", null, () -> false, () -> ResponseEntity.ok("token"));
        for (int i = 0; i < 30; i++) {
            assertEquals(401, limiter.login("other-" + i, "owner-ip", null, () -> false, badCredentials).getStatusCode().value());
        }
        for (int i = 0; i < 50; i++) limiter.login("owner", "attacker-" + i, null, () -> false, badCredentials);
        assertEquals(429, limiter.login("owner", "owner-ip", null, () -> false, () -> fail("La confianza no exime del límite de IP"))
                .getStatusCode().value());
    }

    @Test
    void aFailedLoginDoesNotMakeAnIpTrusted() {
        for (int i = 0; i < 50; i++) limiter.login("ana", "attacker-" + i, null, () -> false, badCredentials);
        assertEquals(429, limiter.login("ana", "attacker-0", null, () -> false, () -> fail("Solo el éxito establece confianza"))
                .getStatusCode().value());
    }

    @Test
    void registrationDefaultWindowExpiresUsingTheInjectedTicker() throws Exception {
        var repository = mock(AccountRepository.class);
        when(repository.findByUsername("ana")).thenReturn(java.util.List.of(new Account()));
        var service = new AccountService(repository, mock(AccountMapper.class), mock(JwtConfig.class), mock(EmailService.class), Runnable::run, formula.bollo.config.SecurityConfigurer.passwordEncoder(),
                java.time.Clock.systemUTC(), org.mockito.Mockito.mock(formula.bollo.repository.FantasyElectionRepository.class),
                org.mockito.Mockito.mock(formula.bollo.service.CacheNotifier.class));
        ReflectionTestUtils.setField(service, "attemptLimiter", limiter);
        var mvc = MockMvcBuilders.standaloneSetup(new AccountController(service)).build();
        for (int i = 0; i < 10; i++) {
            register(mvc).andExpect(status().isConflict());
        }
        register(mvc).andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "900"));
        time.addAndGet(Duration.ofSeconds(899).plusMillis(1).toNanos());
        register(mvc).andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "1"));
        time.addAndGet(Duration.ofMillis(999).toNanos());
        register(mvc).andExpect(status().isConflict());
    }

    private ResultActions register(MockMvc mvc) throws Exception {
        return mvc.perform(post("/account/register")
                .contentType("application/json")
                .content("{\"username\":\"ana\",\"password\":\"password\",\"email\":\"ana@example.com\",\"admin\":0}"));
    }

    @Test
    void successfulLoginDoesNotResetTheTotalAccountFailures() {
        for (int i = 0; i < 49; i++) {
            assertEquals(401, limiter.login("ana", "ip" + i, null, () -> false, badCredentials).getStatusCode().value());
        }
        assertEquals(200, limiter.login("ana", "good-ip", null, () -> false, () -> ResponseEntity.ok("token")).getStatusCode().value());
        assertEquals(401, limiter.login("ana", "last-ip", null, () -> false, badCredentials).getStatusCode().value());
        assertEquals(429, limiter.login("ana", "new-ip", null, () -> false, badCredentials).getStatusCode().value());
        assertEquals(200, limiter.login("ana", "good-ip", null, () -> false, () -> ResponseEntity.ok("owner-token")).getStatusCode().value());
    }

    @Test
    void concurrentFailuresFromDifferentIpsAreAllCounted() throws Exception {
        try (var executor = Executors.newFixedThreadPool(8)) {
            var start = new CountDownLatch(1);
            var tasks = new ArrayList<Future<ResponseEntity<String>>>();
            for (int i = 0; i < 40; i++) {
                String ip = "ip" + i;
                tasks.add(executor.submit(() -> {
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return limiter.login("ana", ip, null, () -> false, badCredentials);
                }));
            }
            start.countDown();
            for (var task : tasks) {
                assertEquals(401, task.get(5, TimeUnit.SECONDS).getStatusCode().value());
            }
        }
        for (int i = 40; i < 50; i++) {
            assertEquals(401, limiter.login("ana", "ip" + i, null, () -> false, badCredentials).getStatusCode().value());
        }
        assertEquals(429, limiter.login("ana", "new-ip", null, () -> false, badCredentials).getStatusCode().value());
    }

    @Test
    void tenFailuresBlockTheNormalizedAccountAndIpUntilTheWindowEnds() {
        for (int i = 0; i < 10; i++) {
            assertEquals(401, limiter.login(" Ana ", "ip1", null, () -> false, badCredentials).getStatusCode().value());
        }
        ResponseEntity<String> blocked = limiter.login("ANA", "ip1", null, () -> false, () -> fail("No autenticar tras el limite"));
        assertEquals(429, blocked.getStatusCode().value());
        assertEquals("900", blocked.getHeaders().getFirst("Retry-After"));
        assertEquals(401, limiter.login("ana", "ip2", null, () -> false, badCredentials).getStatusCode().value());
        time.addAndGet(Duration.ofMinutes(14).plusSeconds(59).toNanos());
        assertEquals("1", limiter.login("ana", "ip1", null, () -> false, badCredentials).getHeaders().getFirst("Retry-After"));
        time.addAndGet(Duration.ofSeconds(1).toNanos());
        assertEquals(401, limiter.login("ana", "ip1", null, () -> false, badCredentials).getStatusCode().value());
    }

    @Test
    void thirtyFailuresAcrossAccountsBlockTheIp() {
        for (int i = 0; i < 30; i++) {
            assertEquals(401, limiter.login("user" + i, "ip1", null, () -> false, badCredentials).getStatusCode().value());
        }
        assertEquals(429, limiter.login("new-user", "ip1", null, () -> false, badCredentials).getStatusCode().value());
        assertEquals(401, limiter.login("new-user", "ip2", null, () -> false, badCredentials).getStatusCode().value());
    }

    @Test
    void successfulLoginResetsOnlyItsAccountCounter() {
        for (int i = 0; i < 9; i++) {
            limiter.login("ana", "ip1", null, () -> false, badCredentials);
        }
        assertEquals(200, limiter.login("ana", "ip1", null, () -> false, () -> ResponseEntity.ok("token")).getStatusCode().value());
        for (int i = 0; i < 10; i++) {
            assertEquals(401, limiter.login("ana", "ip1", null, () -> false, badCredentials).getStatusCode().value());
        }
        assertEquals(429, limiter.login("ana", "ip1", null, () -> false, badCredentials).getStatusCode().value());
        for (int i = 0; i < 11; i++) {
            assertEquals(401, limiter.login("other" + i, "ip1", null, () -> false, badCredentials).getStatusCode().value());
        }
        assertEquals(429, limiter.login("last", "ip1", null, () -> false, badCredentials).getStatusCode().value());
    }

    @Test
    void successfulLoginsDoNotCountAsFailures() {
        for (int i = 0; i < 40; i++) {
            assertEquals(200, limiter.login("ana", "ip1", null, () -> false, () -> ResponseEntity.ok("token")).getStatusCode().value());
        }
    }

    @Test
    void recoveryUsesNormalizedEmailPerIpAndExpires() {
        assertNull(limiter.recovery(" Ana@Example.com ", "ip1"));
        assertNull(limiter.recovery("ana@example.com", "ip1"));
        assertNull(limiter.recovery("ANA@EXAMPLE.COM", "ip1"));
        ResponseEntity<String> blocked = limiter.recovery("ana@example.com", "ip1");
        assertEquals(429, blocked.getStatusCode().value());
        assertEquals("900", blocked.getHeaders().getFirst("Retry-After"));
        time.addAndGet(Duration.ofMinutes(15).toNanos());
        assertNull(limiter.recovery("ana@example.com", "ip1"));
    }

    @Test
    void twentyRecoveryRequestsAcrossEmailsBlockTheIp() {
        for (int i = 0; i < 20; i++) {
            assertNull(limiter.recovery("user" + i + "@example.com", "ip1"));
        }
        assertEquals(429, limiter.recovery("new@example.com", "ip1").getStatusCode().value());
        assertNull(limiter.recovery("new@example.com", "ip2"));
    }

    @Test
    void configuredLimitsAndWindowAreApplied() {
        AccountAttemptLimiter configured = new AccountAttemptLimiter(Duration.ofSeconds(30), 1, 2, 1, 2, 10, 50, 10, time::get);
        assertEquals(401, configured.login("ana", "ip", null, () -> false, badCredentials).getStatusCode().value());
        assertEquals("30", configured.login("ana", "ip", null, () -> false, badCredentials).getHeaders().getFirst("Retry-After"));
        assertNull(configured.recovery("ana@example.com", "ip"));
        assertEquals("30", configured.recovery("ana@example.com", "ip").getHeaders().getFirst("Retry-After"));
    }

    @ParameterizedTest
    @CsvSource({"ip1,ip1", "Aa,BB"})
    void usersSharingAnIpStripeCanAuthenticateConcurrently(String firstIp, String secondIp) throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch otherFinished = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> limiter.login("ana", firstIp, null, () -> false, () -> {
                entered.countDown();
                try {
                    assertTrue(release.await(15, TimeUnit.SECONDS));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(exception);
                }
                return ResponseEntity.ok("token");
            }));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            var second = executor.submit(() -> {
                ResponseEntity<String> response = limiter.login("bea", secondIp, null, () -> false, badCredentials);
                otherFinished.countDown();
                return response;
            });
            assertTrue(otherFinished.await(5, TimeUnit.SECONDS), "Otro usuario de la misma franja no debe esperar al BCrypt");
            assertEquals(401, second.get(5, TimeUnit.SECONDS).getStatusCode().value());
            release.countDown();
            assertEquals(200, first.get(5, TimeUnit.SECONDS).getStatusCode().value());
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @ParameterizedTest
    @CsvSource({"3,30", "30,3"})
    void concurrentLoginsReserveBothLimitsBeforeAuthentication(int accountLimit, int ipLimit) throws Exception {
        int limit = Math.min(accountLimit, ipLimit);
        var configured = new AccountAttemptLimiter(Duration.ofMinutes(15), accountLimit, ipLimit,
                3, 20, 10, 50, 10, time::get);
        var start = new CountDownLatch(1);
        var entered = new CountDownLatch(limit);
        var rejected = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(limit + 1)) {
            var tasks = new ArrayList<Future<ResponseEntity<String>>>();
            try {
                for (int i = 0; i <= limit; i++) {
                    tasks.add(executor.submit(() -> {
                        assertTrue(start.await(5, TimeUnit.SECONDS));
                        var response = configured.login("ana", "ip1", null, () -> false, () -> {
                            entered.countDown();
                            try { assertTrue(release.await(15, TimeUnit.SECONDS)); }
                            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
                            return badCredentials.get();
                        });
                        if (response.getStatusCode().value() == 429) rejected.countDown();
                        return response;
                    }));
                }
                start.countDown();
                assertTrue(entered.await(5, TimeUnit.SECONDS), "Los intentos admitidos deben verificar a la vez");
                assertTrue(rejected.await(5, TimeUnit.SECONDS), "El intento N+1 debe recibir 429 antes de liberar BCrypt");
            } finally { release.countDown(); }
            int failures = 0;
            int limited = 0;
            for (var task : tasks) {
                int status = task.get(5, TimeUnit.SECONDS).getStatusCode().value();
                if (status == 401) failures++;
                else { assertEquals(429, status); limited++; }
            }
            assertEquals(limit, failures);
            assertEquals(1, limited);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 400, 403, 500})
    void nonCredentialResponsesReleaseBothReservations(int status) {
        for (int i = 0; i < 40; i++) {
            assertEquals(status, limiter.login("ana", "ip1", null, () -> false,
                    () -> ResponseEntity.status(status).body("respuesta")).getStatusCode().value());
        }
        assertEquals(401, limiter.login("ana", "ip1", null, () -> false, badCredentials).getStatusCode().value());
    }

    @Test
    void exceptionsReleaseBothReservations() {
        for (int i = 0; i < 40; i++) {
            assertThrows(IllegalStateException.class, () -> limiter.login("ana", "ip1", null, () -> false,
                    () -> { throw new IllegalStateException("Fallo de autenticación"); }));
        }
        assertEquals(401, limiter.login("ana", "ip1", null, () -> false, badCredentials).getStatusCode().value());
    }

    @Test
    void releasingTheLastReservationDoesNotLeaveAnEmptyWindow() {
        limiter.login("ana", "ip1", null, () -> false, () -> ResponseEntity.status(503).build());
        time.addAndGet(Duration.ofMinutes(14).toNanos());
        for (int i = 0; i < 10; i++) limiter.login("ana", "ip1", null, () -> false, badCredentials);
        time.addAndGet(Duration.ofMinutes(1).toNanos());
        assertEquals("840", limiter.login("ana", "ip1", null, () -> false, badCredentials)
                .getHeaders().getFirst("Retry-After"));
    }

    @Test
    void releasingAReservationDoesNotExtendTheWindow() {
        limiter.login("ana", "ip1", null, () -> false, badCredentials);
        time.addAndGet(Duration.ofMinutes(14).toNanos());
        limiter.login("ana", "ip1", null, () -> false, () -> ResponseEntity.status(503).build());
        time.addAndGet(Duration.ofMinutes(1).toNanos());
        for (int i = 0; i < 10; i++) {
            assertEquals(401, limiter.login("ana", "ip1", null, () -> false, badCredentials).getStatusCode().value());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void releaseAfterExpiryDoesNotDecrementTheNewWindow(boolean exception) throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var pending = executor.submit(() -> limiter.login("ana", "ip1", null, () -> false, () -> {
                entered.countDown();
                try { assertTrue(release.await(15, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
                if (exception) throw new IllegalStateException("Fallo de autenticación");
                return ResponseEntity.status(503).build();
            }));
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                time.addAndGet(Duration.ofMinutes(15).toNanos());
                for (int i = 0; i < 10; i++) {
                    assertEquals(401, limiter.login("ana", "ip1", null, () -> false, badCredentials).getStatusCode().value());
                }
            } finally { release.countDown(); }
            if (exception) assertThrows(java.util.concurrent.ExecutionException.class, () -> pending.get(5, TimeUnit.SECONDS));
            else assertEquals(503, pending.get(5, TimeUnit.SECONDS).getStatusCode().value());
            assertEquals(429, limiter.login("ana", "ip1", null, () -> false, badCredentials).getStatusCode().value());
            for (int i = 0; i < 20; i++) limiter.login("other-" + i, "ip1", null, () -> false, badCredentials);
            assertEquals(429, limiter.login("new-user", "ip1", null, () -> false, badCredentials).getStatusCode().value());
        }
    }
}
