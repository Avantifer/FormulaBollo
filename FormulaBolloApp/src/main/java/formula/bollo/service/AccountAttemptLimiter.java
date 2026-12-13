package formula.bollo.service;

import java.time.Duration;
import java.text.Normalizer;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

class AccountAttemptLimiter {
    static final String DEFAULT_WINDOW = "PT15M";
    static final int DEFAULT_LOGIN_ACCOUNT = 10;
    static final int DEFAULT_LOGIN_IP = 30;
    static final int DEFAULT_RECOVERY_EMAIL = 3;
    static final int DEFAULT_RECOVERY_IP = 20;
    static final int DEFAULT_RECOVERY_EMAIL_TOTAL = 10;
    static final int DEFAULT_LOGIN_ACCOUNT_TOTAL = 50;
    static final int DEFAULT_REGISTER_IP = 10;

    private final Cache<String, Attempts> loginAccounts;
    private final Cache<String, AtomicReference<LoginDelay>> loginAccountTotals;
    private final Cache<String, Boolean> trustedLoginIps;
    private final Cache<String, Attempts> deviceAttempts;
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

    // recoveryEmailLimit cuenta por correo+IP (una persona no se bloquea por lo que haga otra);
    // recoveryEmailTotalLimit es el tope del buzon desde todas las IPs, contra el bombardeo de correos.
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
        deviceAttempts = cache(window);
        registerIps = cache(window);
        loginIps = cache(window);
        recoveryEmailIps = cache(window);
        recoveryEmails = cache(window);
        recoveryIps = cache(window);
    }

    static AccountAttemptLimiter withDefaults(LongSupplier ticker) {
        return new AccountAttemptLimiter(Duration.parse(DEFAULT_WINDOW), DEFAULT_LOGIN_ACCOUNT, DEFAULT_LOGIN_IP,
                DEFAULT_RECOVERY_EMAIL, DEFAULT_RECOVERY_IP, DEFAULT_RECOVERY_EMAIL_TOTAL,
                DEFAULT_LOGIN_ACCOUNT_TOTAL, DEFAULT_REGISTER_IP, ticker);
    }

    private <T> Cache<String, T> cache(Duration window) {
        return Caffeine.newBuilder().maximumSize(100_000).expireAfterWrite(window)
                .ticker(ticker::getAsLong).build();
    }

    // Cada franja de IP serializa la comprobacion, la reserva y la finalizacion del intento.
    // BCrypt queda fuera del lock: los intentos en curso ya cuentan para los limites de cuenta+IP e IP.
    // Solo un 401 conserva la reserva; el resto la libera sin renovar la ventana.
    ResponseEntity<String> login(String username, String ip, String deviceToken, BooleanSupplier verifyDevice,
            Supplier<ResponseEntity<String>> authenticate) {
        String normalizedUsername = foldUsername(username);
        String accountKey = normalizedUsername + '\0' + ip;
        Attempts accountAttempts;
        Attempts ipAttempts;
        ReentrantLock lock = loginLocks[(ip.hashCode() & Integer.MAX_VALUE) % loginLocks.length];
        lock.lock();
        try {
            long retry = Math.max(retryAfter(loginAccounts, accountKey, loginAccountLimit),
                    retryAfter(loginIps, ip, loginIpLimit));
            if (retry > 0) {
                return limited(retry);
            }
            if (trustedLoginIps.getIfPresent(accountKey) == null && !claimDeviceAttempt(normalizedUsername, deviceToken, verifyDevice)) {
                retry = claimLoginAttempt(normalizedUsername);
                if (retry > 0) return limited(retry);
            }
            accountAttempts = increment(loginAccounts, accountKey);
            ipAttempts = increment(loginIps, ip);
        } finally {
            lock.unlock();
        }
        ResponseEntity<String> response = null;
        try {
            response = authenticate.get();
            return response;
        } finally {
            lock.lock();
            try {
                if (response != null && response.getStatusCode().value() == 401) {
                    recordAccountFailure(normalizedUsername);
                } else {
                    release(loginAccounts, accountKey, accountAttempts);
                    release(loginIps, ip, ipAttempts);
                    if (response != null && response.getStatusCode().is2xxSuccessful()) {
                        loginAccounts.invalidate(accountKey);
                        trustedLoginIps.put(accountKey, true);
                        if (deviceToken != null) deviceAttempts.invalidate(normalizedUsername + '\0' + deviceToken);
                    }
                }
            } finally {
                lock.unlock();
            }
        }
    }

    private boolean claimDeviceAttempt(String username, String token, BooleanSupplier verifyDevice) {
        AtomicReference<LoginDelay> total = loginAccountTotals.getIfPresent(username);
        if (total == null || total.get().failures() < loginAccountTotalLimit || token == null) return false;
        if (!verifyDevice.getAsBoolean()) return false;
        // Se reclama antes de autenticar: otras IPs comparten el presupuesto de la misma cuenta y token.
        return deviceAttempts.get(username + '\0' + token, ignored -> new Attempts(ticker.getAsLong()))
                .count.incrementAndGet() <= loginAccountLimit;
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

    private Attempts increment(Cache<String, Attempts> cache, String key) {
        Attempts attempts = cache.get(key, ignored -> new Attempts(ticker.getAsLong()));
        attempts.count.incrementAndGet();
        return attempts;
    }

    private void release(Cache<String, Attempts> cache, String key, Attempts attempts) {
        // La ventana puede haber caducado durante BCrypt: nunca decrementar una reserva posterior.
        if (attempts.count.decrementAndGet() == 0) cache.asMap().remove(key, attempts);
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
