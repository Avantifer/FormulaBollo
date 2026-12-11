package formula.bollo.config;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.security.core.userdetails.User;

import formula.bollo.model.AccountDTO;
import formula.bollo.model.AccountUserDetails;
import formula.bollo.entity.Account;

class JwtConfigTest {
    private final JwtConfig jwt = new JwtConfig();

    @Test
    void deviceTokenCanBeValidatedWithoutAnAccount() {
        configureSecret();
        assertTrue(jwt.isValidDeviceToken(jwt.generateDeviceToken(account())));
        assertFalse(jwt.isValidDeviceToken(null));
        assertFalse(jwt.isValidDeviceToken(""));
        assertFalse(jwt.isValidDeviceToken("garbage"));
        assertFalse(jwt.isValidDeviceToken(jwt.generateToken(account())));
        assertFalse(jwt.isValidDeviceToken(jwt.generateRecoveryToken(account())));
        assertFalse(jwt.isValidDeviceToken(io.jsonwebtoken.Jwts.builder()
                .claim("purpose", "device").signWith(jwt.getKey()).compact()));
        assertFalse(jwt.isValidDeviceToken(io.jsonwebtoken.Jwts.builder()
                .claim("purpose", "device")
                .expiration(java.util.Date.from(java.time.Instant.now().minusSeconds(1)))
                .signWith(jwt.getKey()).compact()));
    }

    @Test
    void deviceTokenLastsNinetyDaysSurvivesLogoutAndCannotAuthenticate() {
        configureSecret();
        AccountDTO account = account();
        String token = jwt.generateDeviceToken(account);
        var claims = jwt.extractAllClaims(token);
        assertEquals("device", claims.get("purpose", String.class));
        assertEquals(90 * 24 * 60, JwtConfig.DEVICE_TOKEN_VALIDITY);
        assertEquals(7776000000L, claims.getExpiration().getTime() - claims.getIssuedAt().getTime());
        assertNull(claims.get("tv"));
        account.setTokenVersion(1);
        assertTrue(jwt.isValidDeviceToken(token, account));
        assertFalse(jwt.validateToken(token, new AccountUserDetails(
                new Account(1L, "ana", "hash", 0, "ana@example.com", true, null, 1, 0), java.util.List.of())));
        account.setPassword("nuevo hash");
        assertFalse(jwt.isValidDeviceToken(token, account));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"garbage", "signature", "expired", "session", "recovery", "username",
            "expiration", "fingerprint", "nullAccount", "nullPassword", "nullUsername", "wrongType"})
    void invalidDeviceTokensReturnFalseWithoutThrowing(String invalid) {
        configureSecret();
        AccountDTO account = account();
        var claims = new java.util.HashMap<String, Object>(jwt.extractAllClaims(jwt.generateDeviceToken(account)));
        if (invalid == null || invalid.isEmpty() || "garbage".equals(invalid)) {
            assertFalse(jwt.isValidDeviceToken(invalid, account));
            return;
        }
        switch (invalid) {
            case "expired" -> claims.put("exp", java.util.Date.from(java.time.Instant.now().minusSeconds(1)));
            case "session", "recovery" -> claims.put("purpose", invalid);
            case "username" -> claims.put("sub", "otra");
            case "expiration" -> claims.remove("exp");
            case "fingerprint" -> claims.put("credentialFingerprint", "otro hash");
            case "nullAccount" -> account = null;
            case "nullPassword" -> account.setPassword(null);
            case "nullUsername" -> account.setUsername(null);
            case "wrongType" -> claims.put("purpose", java.util.List.of("device"));
        }
        String token = io.jsonwebtoken.Jwts.builder().claims(claims).signWith("signature".equals(invalid)
                ? io.jsonwebtoken.security.Keys.hmacShaKeyFor("x".repeat(64).getBytes(java.nio.charset.StandardCharsets.UTF_8))
                : jwt.getKey()).compact();
        assertFalse(jwt.isValidDeviceToken(token, account));
    }

    @Test
    void confirmationTokenLastsFortyEightHoursAndCannotAuthenticate() {
        configureSecret();
        String token = jwt.generateConfirmationToken(account());
        var claims = jwt.extractAllClaims(token);
        assertEquals("confirm", claims.get("purpose", String.class));
        assertEquals(172800000L, claims.getExpiration().getTime() - claims.getIssuedAt().getTime());
        assertEquals("ana", jwt.extractConfirmationUsername(token, account()));
        assertFalse(jwt.validateToken(token, User.withUsername("ana").password("hash").authorities("USER").build()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"signature", "expired", "purpose", "fingerprint", "username", "expiration", "malformed"})
    void rejectsInvalidConfirmationLinks(String invalid) {
        configureSecret();
        var claims = new java.util.HashMap<String, Object>(jwt.extractAllClaims(jwt.generateConfirmationToken(account())));
        switch (invalid) {
            case "expired" -> claims.put("exp", java.util.Date.from(java.time.Instant.now().minusSeconds(1)));
            case "purpose" -> claims.put("purpose", "session");
            case "fingerprint" -> claims.put("credentialFingerprint", "old");
            case "username" -> claims.put("sub", "otra");
            case "expiration" -> claims.remove("exp");
        }
        String token = io.jsonwebtoken.Jwts.builder().claims(claims).signWith("signature".equals(invalid)
                ? io.jsonwebtoken.security.Keys.hmacShaKeyFor("x".repeat(64).getBytes(java.nio.charset.StandardCharsets.UTF_8))
                : jwt.getKey()).compact();
        String link = "malformed".equals(invalid) ? "invalid" : token;
        assertThrows(io.jsonwebtoken.JwtException.class, () -> jwt.extractConfirmationUsername(link, account()));
    }

    @Test
    void newSessionTokensExpireAfterFifteenDays() {
        configureSecret();
        var claims = jwt.extractAllClaims(jwt.generateToken(account()));

        assertEquals(1296000000L, claims.getExpiration().getTime() - claims.getIssuedAt().getTime());
        assertEquals("session", claims.get("purpose", String.class));
        assertEquals(0, claims.get("tv", Integer.class));
    }

    @Test
    void recoveryTokensStillExpireAfterThirtyMinutes() {
        configureSecret();
        var claims = jwt.extractAllClaims(jwt.generateRecoveryToken(account()));

        assertEquals(1800000L, claims.getExpiration().getTime() - claims.getIssuedAt().getTime());
        assertEquals("recovery", claims.get("purpose", String.class));
        assertEquals(0, claims.get("tv", Integer.class));
    }

    @Test
    void recoveryRequiresTheCurrentAccountVersionIncludingVersionZero() {
        configureSecret();
        Account account = new Account(1L, "ana", "hash", 0, "ana@example.com", true, null, 0, 0);
        String token = jwt.generateRecoveryToken(account());
        assertTrue(jwt.validateToken(token, new AccountUserDetails(account, java.util.List.of())));
        var claims = new java.util.HashMap<String, Object>(jwt.extractAllClaims(token));
        claims.remove("tv");
        String legacy = io.jsonwebtoken.Jwts.builder().claims(claims).signWith(jwt.getKey()).compact();
        assertFalse(jwt.validateToken(legacy, new AccountUserDetails(account, java.util.List.of())));
        account.setTokenVersion(1);
        assertFalse(jwt.validateToken(token, new AccountUserDetails(account, java.util.List.of())));
    }

    @Test
    void previouslyIssuedThirtyDaySessionTokensRemainValid() {
        configureSecret();
        String token = jwt.generateToken(account(), 43200);

        assertTrue(jwt.validateToken(token, new AccountUserDetails(
                new Account(1L, "ana", "hash", 0, "ana@example.com", true, null, 0, 0), java.util.List.of())));
    }

    @Test
    void sessionValidationFailsClosedWithoutAccountVersion() {
        configureSecret();
        String token = jwt.generateToken(account());
        assertFalse(jwt.validateToken(token, User.withUsername("ana").password("hash").authorities("USER").build()));
    }

    private void configureSecret() {
        ReflectionTestUtils.setField(jwt, "secret", "0123456789012345678901234567890123456789012345678901234567890123");
    }

    private AccountDTO account() {
        return new AccountDTO(1L, "ana", "hash", 0, "ana@example.com", 0);
    }

    @Test
    void thirtyOneByteSecretIsRejectedAtStartup() {
        ReflectionTestUtils.setField(jwt, "secret", "a".repeat(31));

        IllegalStateException exception = assertThrows(IllegalStateException.class, jwt::validateSecret);

        assertEquals("jwt.secret debe tener al menos 32 bytes", exception.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"01234567890123456789012345678901", "éééééééééééééééé"})
    void thirtyTwoUtf8BytesAreAccepted(String secret) {
        ReflectionTestUtils.setField(jwt, "secret", secret);

        assertDoesNotThrow(jwt::validateSecret);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "                                "})
    void nullEmptyOrBlankSecretIsRejected(String secret) {
        ReflectionTestUtils.setField(jwt, "secret", secret);

        IllegalStateException exception = assertThrows(IllegalStateException.class, jwt::validateSecret);

        assertEquals("jwt.secret debe tener al menos 32 bytes", exception.getMessage());
    }
}
