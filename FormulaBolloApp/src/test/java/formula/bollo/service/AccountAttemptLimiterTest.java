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
    private final AccountAttemptLimiter limiter = new AccountAttemptLimiter(Duration.ofMinutes(15), 10, 30, 3, 20, time::get);
    private final Supplier<ResponseEntity<String>> badCredentials = () -> ResponseEntity.status(401).body("invalid");

    @Test
    void fiftyFailuresAcrossIpsDelayOnlyTheNormalizedAccountForOneSecond() {
        for (int i = 0; i < 50; i++) {
            assertEquals(401, limiter.login(" Ana ", "ip" + i, badCredentials).getStatusCode().value());
        }
        ResponseEntity<String> blocked = limiter.login("ANA", "new-ip", () -> {
            fail("No autenticar durante el retardo de la cuenta");
            return ResponseEntity.ok("token");
        });
        assertEquals(429, blocked.getStatusCode().value());
        assertEquals("1", blocked.getHeaders().getFirst("Retry-After"));
        assertEquals(200, limiter.login("other", "new-ip", () -> ResponseEntity.ok("token")).getStatusCode().value());

        time.addAndGet(Duration.ofSeconds(1).toNanos());
        assertEquals(200, limiter.login("ana", "new-ip", () -> ResponseEntity.ok("token")).getStatusCode().value());
    }

    @ParameterizedTest
    @ValueSource(strings = {" USER4 ", "úser4", "u\u0301ser4", "üSÉR4", "ußer4"})
    void loginCounterUsesMariaDbGeneralCiUsernameEquivalence(String spelling) {
        for (int i = 0; i < 10; i++) {
            assertEquals(401, limiter.login("user4", "ip1", badCredentials).getStatusCode().value());
        }
        assertEquals(429, limiter.login(spelling, "ip1", () -> fail("Alias del mismo usuario"))
                .getStatusCode().value());
        assertEquals(401, limiter.login(spelling, "ip2", badCredentials).getStatusCode().value());
    }

    @Test
    void accountWideDelayAlsoUsesAccentInsensitiveUsernameKeys() {
        for (int i = 0; i < 50; i++) {
            assertEquals(401, limiter.login("user4", "ip" + i, badCredentials).getStatusCode().value());
        }
        var blocked = limiter.login(" ÚSER4 ", "new-ip", () -> fail("Misma cuenta desde otra IP"));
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
        var progressive = new AccountAttemptLimiter(Duration.ofMinutes(15), 10, 30, 3, 20, 10, 2, time::get);
        assertEquals(401, progressive.login("ana", "first", badCredentials).getStatusCode().value());
        assertEquals(401, progressive.login("ana", "second", badCredentials).getStatusCode().value());
        int[] seconds = {1, 2, 4, 8, 16, 32, 60, 60};
        for (int i = 0; i < seconds.length; i++) {
            String ip = "next-" + i;
            var blocked = assertTimeoutPreemptively(Duration.ofMillis(500),
                    () -> progressive.login("ana", ip, () -> fail("Durante el retardo no se autentica")));
            assertEquals(429, blocked.getStatusCode().value());
            assertEquals(Integer.toString(seconds[i]), blocked.getHeaders().getFirst("Retry-After"));
            time.addAndGet(Duration.ofSeconds(seconds[i]).minusNanos(1).toNanos());
            assertEquals("1", progressive.login("ana", ip, badCredentials).getHeaders().getFirst("Retry-After"));
            time.incrementAndGet();
            assertEquals(401, progressive.login("ana", ip, badCredentials).getStatusCode().value());
        }
    }

    @Test
    void delayRetryAfterRoundsUpFractionalSeconds() {
        var progressive = new AccountAttemptLimiter(Duration.ofMinutes(15), 10, 30, 3, 20, 10, 2, time::get);
        progressive.login("ana", "ip1", badCredentials);
        progressive.login("ana", "ip2", badCredentials);
        time.addAndGet(Duration.ofSeconds(1).toNanos());
        assertEquals(401, progressive.login("ana", "ip3", badCredentials).getStatusCode().value());
        time.addAndGet(Duration.ofMillis(1).toNanos());
        assertEquals("2", progressive.login("ana", "ip4", badCredentials).getHeaders().getFirst("Retry-After"));
        time.addAndGet(Duration.ofMillis(999).toNanos());
        assertEquals("1", progressive.login("ana", "ip4", badCredentials).getHeaders().getFirst("Retry-After"));
    }

    @Test
    void exactlyOneCrossIpAttemptClaimsTheExpiredDelayBeforeAuthenticationFinishes() throws Exception {
        var progressive = new AccountAttemptLimiter(Duration.ofMinutes(15), 10, 30, 3, 20, 10, 2, time::get);
        progressive.login("ana", "first", badCredentials);
        progressive.login("ana", "second", badCredentials);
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
                        var response = progressive.login("ana", ip, () -> {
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
        assertEquals(200, limiter.login("úser4", "owner-ip", () -> ResponseEntity.ok("token")).getStatusCode().value());
        time.set(ageNanos);
        for (int i = 0; i < 50; i++) {
            assertEquals(401, limiter.login("user4", "attacker-" + i, badCredentials).getStatusCode().value());
        }
        var response = limiter.login("USER4", "owner-ip", () -> ResponseEntity.ok("owner-token"));
        assertEquals(expectedStatus, response.getStatusCode().value());
        assertEquals(429, limiter.login("user4", "unknown-ip", badCredentials).getStatusCode().value());
    }

    @Test
    void trustIsScopedToTheAccount() {
        limiter.login("ana", "owner-ip", () -> ResponseEntity.ok("token"));
        for (int i = 0; i < 50; i++) limiter.login("other", "attacker-" + i, badCredentials);
        assertEquals(429, limiter.login("other", "owner-ip", () -> fail("La confianza no pasa a otra cuenta"))
                .getStatusCode().value());
    }

    @Test
    void trustedIpStillCannotBypassTheAccountIpFailureLimitDuringAnAttack() {
        limiter.login("ana", "owner-ip", () -> ResponseEntity.ok("token"));
        for (int i = 0; i < 50; i++) limiter.login("ana", "attacker-" + i, badCredentials);
        for (int i = 0; i < 10; i++) {
            assertEquals(401, limiter.login("ana", "owner-ip", badCredentials).getStatusCode().value());
        }
        assertEquals(429, limiter.login("ana", "owner-ip", () -> ResponseEntity.ok("token")).getStatusCode().value());
    }

    @Test
    void trustedIpStillCannotBypassTheGlobalIpFailureLimit() {
        limiter.login("owner", "owner-ip", () -> ResponseEntity.ok("token"));
        for (int i = 0; i < 30; i++) {
            assertEquals(401, limiter.login("other-" + i, "owner-ip", badCredentials).getStatusCode().value());
        }
        for (int i = 0; i < 50; i++) limiter.login("owner", "attacker-" + i, badCredentials);
        assertEquals(429, limiter.login("owner", "owner-ip", () -> fail("La confianza no exime del límite de IP"))
                .getStatusCode().value());
    }

    @Test
    void aFailedLoginDoesNotMakeAnIpTrusted() {
        for (int i = 0; i < 50; i++) limiter.login("ana", "attacker-" + i, badCredentials);
        assertEquals(429, limiter.login("ana", "attacker-0", () -> fail("Solo el éxito establece confianza"))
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
            assertEquals(401, limiter.login("ana", "ip" + i, badCredentials).getStatusCode().value());
        }
        assertEquals(200, limiter.login("ana", "good-ip", () -> ResponseEntity.ok("token")).getStatusCode().value());
        assertEquals(401, limiter.login("ana", "last-ip", badCredentials).getStatusCode().value());
        assertEquals(429, limiter.login("ana", "new-ip", badCredentials).getStatusCode().value());
        assertEquals(200, limiter.login("ana", "good-ip", () -> ResponseEntity.ok("owner-token")).getStatusCode().value());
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
                    return limiter.login("ana", ip, badCredentials);
                }));
            }
            start.countDown();
            for (var task : tasks) {
                assertEquals(401, task.get(5, TimeUnit.SECONDS).getStatusCode().value());
            }
        }
        for (int i = 40; i < 50; i++) {
            assertEquals(401, limiter.login("ana", "ip" + i, badCredentials).getStatusCode().value());
        }
        assertEquals(429, limiter.login("ana", "new-ip", badCredentials).getStatusCode().value());
    }

    @Test
    void tenFailuresBlockTheNormalizedAccountAndIpUntilTheWindowEnds() {
        for (int i = 0; i < 10; i++) {
            assertEquals(401, limiter.login(" Ana ", "ip1", badCredentials).getStatusCode().value());
        }
        ResponseEntity<String> blocked = limiter.login("ANA", "ip1", () -> fail("No autenticar tras el limite"));
        assertEquals(429, blocked.getStatusCode().value());
        assertEquals("900", blocked.getHeaders().getFirst("Retry-After"));
        assertEquals(401, limiter.login("ana", "ip2", badCredentials).getStatusCode().value());
        time.addAndGet(Duration.ofMinutes(14).plusSeconds(59).toNanos());
        assertEquals("1", limiter.login("ana", "ip1", badCredentials).getHeaders().getFirst("Retry-After"));
        time.addAndGet(Duration.ofSeconds(1).toNanos());
        assertEquals(401, limiter.login("ana", "ip1", badCredentials).getStatusCode().value());
    }

    @Test
    void thirtyFailuresAcrossAccountsBlockTheIp() {
        for (int i = 0; i < 30; i++) {
            assertEquals(401, limiter.login("user" + i, "ip1", badCredentials).getStatusCode().value());
        }
        assertEquals(429, limiter.login("new-user", "ip1", badCredentials).getStatusCode().value());
        assertEquals(401, limiter.login("new-user", "ip2", badCredentials).getStatusCode().value());
    }

    @Test
    void successfulLoginResetsOnlyItsAccountCounter() {
        for (int i = 0; i < 9; i++) {
            limiter.login("ana", "ip1", badCredentials);
        }
        assertEquals(200, limiter.login("ana", "ip1", () -> ResponseEntity.ok("token")).getStatusCode().value());
        for (int i = 0; i < 10; i++) {
            assertEquals(401, limiter.login("ana", "ip1", badCredentials).getStatusCode().value());
        }
        assertEquals(429, limiter.login("ana", "ip1", badCredentials).getStatusCode().value());
        for (int i = 0; i < 11; i++) {
            assertEquals(401, limiter.login("other" + i, "ip1", badCredentials).getStatusCode().value());
        }
        assertEquals(429, limiter.login("last", "ip1", badCredentials).getStatusCode().value());
    }

    @Test
    void successfulLoginsDoNotCountAsFailures() {
        for (int i = 0; i < 40; i++) {
            assertEquals(200, limiter.login("ana", "ip1", () -> ResponseEntity.ok("token")).getStatusCode().value());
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
        AccountAttemptLimiter configured = new AccountAttemptLimiter(Duration.ofSeconds(30), 1, 2, 1, 2, time::get);
        assertEquals(401, configured.login("ana", "ip", badCredentials).getStatusCode().value());
        assertEquals("30", configured.login("ana", "ip", badCredentials).getHeaders().getFirst("Retry-After"));
        assertNull(configured.recovery("ana@example.com", "ip"));
        assertEquals("30", configured.recovery("ana@example.com", "ip").getHeaders().getFirst("Retry-After"));
    }

    @Test
    void loginOnAnotherIpCanProceedWhileAnAuthenticationIsWaiting() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch otherFinished = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> limiter.login("ana", "ip1", () -> {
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
                ResponseEntity<String> response = limiter.login("ana", "ip2", badCredentials);
                otherFinished.countDown();
                return response;
            });
            assertTrue(otherFinished.await(5, TimeUnit.SECONDS), "Otra IP no debe esperar al BCrypt de la primera");
            assertEquals(401, second.get(5, TimeUnit.SECONDS).getStatusCode().value());
            release.countDown();
            assertEquals(200, first.get(5, TimeUnit.SECONDS).getStatusCode().value());
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }
}
