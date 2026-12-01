package formula.bollo.service;

import java.time.Duration;
import java.text.Normalizer;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

class AccountAttemptLimiter {
    private static final int DEFAULT_RECOVERY_EMAIL_TOTAL = 10;
    private static final int DEFAULT_LOGIN_ACCOUNT_TOTAL = 50;

    private final Cache<String, Attempts> loginAccounts;
    private final Cache<String, AtomicReference<LoginDelay>> loginAccountTotals;
    private final Cache<String, Boolean> trustedLoginIps;
    private final Cache<String, Attempts> registerIps;
    private final Cache<String, Attempts> loginIps;
    private final Cache<String, Attempts> recoveryEmailIps;
    private final Cache<String, Attempts> recoveryEmails;
    private final Cache<String, Attempts> recoveryIps;
    private final long windowNanos;
    private final LongSupplier ticker;
    private final int loginAccountLimit;
    private final int loginAccountTotalLimit;
    private final int loginIpLimit;
    private final int registerIpLimit;
    private final int recoveryEmailLimit;
    private final int recoveryIpLimit;
    private final int recoveryEmailTotalLimit;
    private final ReentrantLock[] loginLocks = new ReentrantLock[64];
    private final ReentrantLock recoveryLock = new ReentrantLock();

    AccountAttemptLimiter(Duration window, int loginAccountLimit, int loginIpLimit,
            int recoveryEmailLimit, int recoveryIpLimit, LongSupplier ticker) {
        this(window, loginAccountLimit, loginIpLimit, recoveryEmailLimit, recoveryIpLimit,
                DEFAULT_RECOVERY_EMAIL_TOTAL, ticker);
    }

    // recoveryEmailLimit cuenta por correo+IP (una persona no se bloquea por lo que haga otra);
    // recoveryEmailTotalLimit es el tope del buzon desde todas las IPs, contra el bombardeo de correos.
    AccountAttemptLimiter(Duration window, int loginAccountLimit, int loginIpLimit,
            int recoveryEmailLimit, int recoveryIpLimit, int recoveryEmailTotalLimit, LongSupplier ticker) {
        this(window, loginAccountLimit, loginIpLimit, recoveryEmailLimit, recoveryIpLimit,
                recoveryEmailTotalLimit, DEFAULT_LOGIN_ACCOUNT_TOTAL, ticker);
    }

    AccountAttemptLimiter(Duration window, int loginAccountLimit, int loginIpLimit,
            int recoveryEmailLimit, int recoveryIpLimit, int recoveryEmailTotalLimit,
            int loginAccountTotalLimit, LongSupplier ticker) {
        this(window, loginAccountLimit, loginIpLimit, recoveryEmailLimit, recoveryIpLimit,
                recoveryEmailTotalLimit, loginAccountTotalLimit, 10, ticker);
    }

    AccountAttemptLimiter(Duration window, int loginAccountLimit, int loginIpLimit,
            int recoveryEmailLimit, int recoveryIpLimit, int recoveryEmailTotalLimit,
            int loginAccountTotalLimit, int registerIpLimit, LongSupplier ticker) {
        if (window.isZero() || window.isNegative() || loginAccountLimit < 1 || loginIpLimit < 1
                || recoveryEmailLimit < 1 || recoveryIpLimit < 1 || recoveryEmailTotalLimit < 1
                || loginAccountTotalLimit < 1 || registerIpLimit < 1) {
            throw new IllegalArgumentException("Los limites y la ventana deben ser positivos");
        }
        this.windowNanos = window.toNanos();
        this.ticker = ticker;
        this.loginAccountLimit = loginAccountLimit;
        this.loginAccountTotalLimit = loginAccountTotalLimit;
        this.loginIpLimit = loginIpLimit;
        this.registerIpLimit = registerIpLimit;
        this.recoveryEmailLimit = recoveryEmailLimit;
        this.recoveryIpLimit = recoveryIpLimit;
        this.recoveryEmailTotalLimit = recoveryEmailTotalLimit;
        for (int i = 0; i < loginLocks.length; i++) {
            loginLocks[i] = new ReentrantLock();
        }
        loginAccounts = cache(window);
        loginAccountTotals = cache(window);
        trustedLoginIps = cache(Duration.ofDays(30));
        registerIps = cache(window);
        loginIps = cache(window);
        recoveryEmailIps = cache(window);
        recoveryEmails = cache(window);
        recoveryIps = cache(window);
    }

    private <T> Cache<String, T> cache(Duration window) {
        return Caffeine.newBuilder().maximumSize(100_000).expireAfterWrite(window)
                .ticker(ticker::getAsLong).build();
    }

    // La comprobacion y el registro del fallo se serializan para cada IP.
    // ReentrantLock y no synchronized: aqui dentro se consulta la BD y se hace BCrypt, y en Java 21
    // un synchronized fija el hilo virtual al hilo del sistema mientras espera.
    ResponseEntity<String> login(String username, String ip, Supplier<ResponseEntity<String>> authenticate) {
        ReentrantLock lock = loginLocks[(ip.hashCode() & Integer.MAX_VALUE) % loginLocks.length];
        lock.lock();
        try {
            String normalizedUsername = foldUsername(username);
            String accountKey = normalizedUsername + '\0' + ip;
            long retry = Math.max(retryAfter(loginAccounts, accountKey, loginAccountLimit),
                    retryAfter(loginIps, ip, loginIpLimit));
            if (retry > 0) {
                return limited(retry);
            }
            if (trustedLoginIps.getIfPresent(accountKey) == null) {
                retry = claimLoginAttempt(normalizedUsername);
                if (retry > 0) return limited(retry);
            }
            ResponseEntity<String> response = authenticate.get();
            if (response.getStatusCode().is2xxSuccessful()) {
                loginAccounts.invalidate(accountKey);
                trustedLoginIps.put(accountKey, true);
            } else if (response.getStatusCode().value() == 401) {
                increment(loginAccounts, accountKey);
                recordAccountFailure(normalizedUsername);
                increment(loginIps, ip);
            }
            return response;
        } finally {
            lock.unlock();
        }
    }

    // Se llama tras validar los datos; la consulta y el guardado quedan fuera del lock.
    ResponseEntity<String> register(String ip) {
        ReentrantLock lock = loginLocks[(ip.hashCode() & Integer.MAX_VALUE) % loginLocks.length];
        lock.lock();
        try {
            long retry = retryAfter(registerIps, ip, registerIpLimit);
            if (retry > 0) return limited(retry);
            increment(registerIps, ip);
            return null;
        } finally {
            lock.unlock();
        }
    }

    private long claimLoginAttempt(String username) {
        AtomicReference<LoginDelay> total = loginAccountTotals.getIfPresent(username);
        if (total == null) return 0;
        while (true) {
            LoginDelay delay = total.get();
            if (delay.failures() < loginAccountTotalLimit) return 0;
            long now = ticker.getAsLong();
            long remaining = delay.nextAttempt() - now;
            if (remaining > 0) return (remaining + 999_999_999L) / 1_000_000_000L;
            // Las IPs tienen locks distintos: reservar antes de autenticar evita que entren juntas.
            LoginDelay reserved = new LoginDelay(delay.failures(), now + delayNanos(delay.failures() + 1));
            if (total.compareAndSet(delay, reserved)) return 0;
        }
    }

    private void recordAccountFailure(String username) {
        AtomicReference<LoginDelay> total = loginAccountTotals.get(username,
                ignored -> new AtomicReference<>(new LoginDelay(0, 0)));
        long now = ticker.getAsLong();
        total.updateAndGet(previous -> {
            long failures = previous.failures() + 1;
            long delay = failures < loginAccountTotalLimit ? 0 : delayNanos(failures);
            long next = delay == 0 ? previous.nextAttempt()
                    : now + (previous.failures() < loginAccountTotalLimit ? delay
                            : Math.max(delay, previous.nextAttempt() - now));
            return new LoginDelay(failures, next);
        });
    }

    private long delayNanos(long failures) {
        int exponent = (int) Math.min(6L, failures - loginAccountTotalLimit);
        return Duration.ofSeconds(Math.min(60, 1 << exponent)).toNanos();
    }

    private record LoginDelay(long failures, long nextAttempt) {}

    ResponseEntity<String> recovery(String email, String ip) {
        String normalizedEmail = normalize(email);
        String emailIpKey = normalizedEmail + '\0' + ip;
        recoveryLock.lock();
        try {
            long retry = Math.max(
                    Math.max(retryAfter(recoveryEmailIps, emailIpKey, recoveryEmailLimit),
                            retryAfter(recoveryEmails, normalizedEmail, recoveryEmailTotalLimit)),
                    retryAfter(recoveryIps, ip, recoveryIpLimit));
            if (retry > 0) {
                return limited(retry);
            }
            increment(recoveryEmailIps, emailIpKey);
            increment(recoveryEmails, normalizedEmail);
            increment(recoveryIps, ip);
            return null;
        } finally {
            recoveryLock.unlock();
        }
    }

    private long retryAfter(Cache<String, Attempts> cache, String key, int limit) {
        Attempts attempts = cache.getIfPresent(key);
        return attempts == null || attempts.count.get() < limit ? 0
                : Math.max(1, (windowNanos - (ticker.getAsLong() - attempts.started) + 999_999_999L) / 1_000_000_000L);
    }

    private void increment(Cache<String, Attempts> cache, String key) {
        cache.get(key, ignored -> new Attempts(ticker.getAsLong())).count.incrementAndGet();
    }

    private ResponseEntity<String> limited(long seconds) {
        return ResponseEntity.status(429).header(HttpHeaders.RETRY_AFTER, Long.toString(seconds))
                .body("Demasiados intentos. Intentalo mas tarde");
    }

    static String normalize(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }

    private static String foldUsername(String value) {
        return Normalizer.normalize(normalize(value), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").replace('\u00df', 's');
    }

    private static class Attempts {
        private final long started;
        private final AtomicInteger count = new AtomicInteger();

        private Attempts(long started) {
            this.started = started;
        }
    }
}
