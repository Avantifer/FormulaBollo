package formula.bollo.config;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.security.core.userdetails.User;

import formula.bollo.model.AccountDTO;

class JwtConfigTest {
    private final JwtConfig jwt = new JwtConfig();

    @Test
    void newSessionTokensExpireAfterSevenDays() {
        configureSecret();
        var claims = jwt.extractAllClaims(jwt.generateToken(account()));

        assertEquals(604800000L, claims.getExpiration().getTime() - claims.getIssuedAt().getTime());
        assertEquals("session", claims.get("purpose", String.class));
    }

    @Test
    void recoveryTokensStillExpireAfterThirtyMinutes() {
        configureSecret();
        var claims = jwt.extractAllClaims(jwt.generateRecoveryToken(account()));

        assertEquals(1800000L, claims.getExpiration().getTime() - claims.getIssuedAt().getTime());
        assertEquals("recovery", claims.get("purpose", String.class));
    }

    @Test
    void previouslyIssuedThirtyDaySessionTokensRemainValid() {
        configureSecret();
        String token = jwt.generateToken(account(), 43200);

        assertTrue(jwt.validateToken(token, User.withUsername("ana").password("hash").authorities("USER").build()));
    }

    private void configureSecret() {
        ReflectionTestUtils.setField(jwt, "secret", "0123456789012345678901234567890123456789012345678901234567890123");
    }

    private AccountDTO account() {
        return new AccountDTO(1L, "ana", "hash", 0, "ana@example.com");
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
