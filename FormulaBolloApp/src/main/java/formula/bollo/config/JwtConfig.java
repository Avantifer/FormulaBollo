package formula.bollo.config;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.function.Function;

import javax.crypto.SecretKey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

import formula.bollo.model.AccountDTO;
import formula.bollo.model.AccountUserDetails;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;

@Component
public class JwtConfig implements Serializable {
    private static final long serialVersionUID = -2550185165626007488L;
    public static final int JWT_TOKEN_VALIDITY = 60 * 24 * 15; // La sesión caduca a los 15 días.
    public static final int RECOVERY_TOKEN_VALIDITY = 30; // minutes: el enlace del correo caduca pronto
    public static final int RECOVERY_EXCHANGE_TOKEN_VALIDITY = 15; // minutes: el token canjeado solo vive en memoria
    public static final int DEVICE_TOKEN_VALIDITY = 90 * 24 * 60; // El dispositivo se recuerda durante 90 días.
    public static final String DEVICE_TOKEN_HEADER = "X-Device-Token";

    @Value("${jwt.secret}")
    private String secret;

    @PostConstruct
    void validateSecret() {
        if (secret == null || secret.isBlank() || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("jwt.secret debe tener al menos 32 bytes");
        }
    }

    /**
     * Generate a JWT token for the account.
     *
     * @param accountDTO AccountDTO
     * @return JWT token generated for the account
     */
    public String generateToken(AccountDTO accountDTO) {
        return generateToken(accountDTO, JWT_TOKEN_VALIDITY);
    }

    /**
     * Generate a JWT token for the account with a custom validity.
     *
     * @param accountDTO      AccountDTO
     * @param validityMinutes minutes until the token expires
     * @return JWT token generated for the account
     */
    public String generateToken(AccountDTO accountDTO, int validityMinutes) {
        return generateToken(accountDTO, validityMinutes, "session");
    }

    public String generateRecoveryToken(AccountDTO accountDTO) {
        return generateRecoveryToken(accountDTO, RECOVERY_TOKEN_VALIDITY);
    }

    public String generateRecoveryToken(AccountDTO accountDTO, int validityMinutes) {
        return generateToken(accountDTO, validityMinutes, "recovery");
    }

    public String generateDeviceToken(AccountDTO accountDTO) {
        return generateToken(accountDTO, DEVICE_TOKEN_VALIDITY, "device");
    }

    public boolean isValidDeviceToken(String token) {
        try {
            Claims claims = extractAllClaims(token);
            return claims.getExpiration() != null
                    && claims.getExpiration().after(new Date())
                    && "device".equals(claims.get("purpose", String.class));
        } catch (JwtException | IllegalArgumentException exception) {
            return false;
        }
    }

    public boolean isValidDeviceToken(String token, AccountDTO account) {
        if (account == null || account.getUsername() == null || account.getPassword() == null
                || !isValidDeviceToken(token)) return false;
        try {
            Claims claims = extractAllClaims(token);
            return account.getUsername().equals(claims.getSubject())
                    && credentialFingerprint(account.getPassword())
                            .equals(claims.get("credentialFingerprint", String.class));
        } catch (JwtException | IllegalArgumentException exception) {
            return false;
        }
    }

    public String generateConfirmationToken(AccountDTO accountDTO) {
        return generateToken(accountDTO, 48 * 60, "confirm");
    }

    public String extractConfirmationUsername(String token, AccountDTO accountDTO) {
        Claims claims = extractAllClaims(token);
        if (!"confirm".equals(claims.get("purpose", String.class))
                || claims.getExpiration() == null
                || accountDTO == null || accountDTO.getPassword() == null
                || !accountDTO.getUsername().equals(claims.getSubject())
                || !credentialFingerprint(accountDTO.getPassword())
                        .equals(claims.get("credentialFingerprint", String.class))) {
            throw new MalformedJwtException("El enlace no es válido o ha caducado");
        }
        return claims.getSubject();
    }

    private String generateToken(AccountDTO accountDTO, int validityMinutes, String purpose) {
        Instant issuedAt = Instant.now();
        Date expiration = Date.from(issuedAt.plusSeconds(validityMinutes * 60L));

        return Jwts.builder()
                .subject(accountDTO.getUsername())
                .claim("userId", accountDTO.getId())
                .claim("admin", accountDTO.getAdmin())
                .claim("purpose", purpose)
                .claim("exchanged", "recovery".equals(purpose)
                        && validityMinutes == RECOVERY_EXCHANGE_TOKEN_VALIDITY ? true : null)
                .claim("tv", "session".equals(purpose) || "recovery".equals(purpose) ? accountDTO.getTokenVersion() : null)
                .claim("credentialFingerprint", credentialFingerprint(accountDTO.getPassword()))
                .issuedAt(Date.from(issuedAt))
                .expiration(expiration)
                .signWith(this.getKey())
                .compact();
    }

    /**
     * Extracts the username from the provided JWT token.
     *
     * @param token the JWT token from which to extract the username
     * @return the username contained in the token
     */
    public String extractUsername(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    /**
     * Extracts the expiration date from the provided JWT token.
     *
     * @param token the JWT token from which to extract the expiration date
     * @return the expiration date of the token
     */
    public Date extractExpiration(String token) {
        return extractClaim(token, Claims::getExpiration);
    }

    /**
     * Extracts a specific claim from the JWT token using the provided claims
     * resolver.
     *
     * @param <T>            the type of the claim to extract
     * @param token          the JWT token from which to extract the claim
     * @param claimsResolver a function that defines how to extract the claim
     * @return the extracted claim of type T
     */
    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = extractAllClaims(token);
        return claimsResolver.apply(claims);
    }

    /**
     * Extracts all claims from the provided JWT token.
     *
     * @param token the JWT token from which to extract claims
     * @return the claims contained in the token
     */
    public Claims extractAllClaims(String token) {
        return Jwts
                .parser()
                .verifyWith(this.getKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    /**
     * Checks if the provided JWT token has expired.
     *
     * @param token the JWT token to check for expiration
     * @return true if the token is expired, false otherwise
     */
    private Boolean isTokenExpired(String token) {
        return extractExpiration(token).before(new Date());
    }

    /**
     * Validates the provided JWT token by comparing the extracted username with the
     * user details
     * and checking if the token is not expired.
     *
     * @param token       the JWT token to validate
     * @param userDetails the user details to compare against the token's username
     * @return true if the token is valid, false otherwise
     */
    public boolean validateToken(String token, UserDetails userDetails) {
        Claims claims = extractAllClaims(token);
        String purpose = claims.get("purpose", String.class);
        return userDetails.getUsername().equals(claims.getSubject())
                && ("session".equals(purpose) || "recovery".equals(purpose))
                && matchesTokenVersion(claims, userDetails)
                && userDetails.getPassword() != null
                && credentialFingerprint(userDetails.getPassword())
                        .equals(claims.get("credentialFingerprint", String.class))
                && !isTokenExpired(token);
    }

    private boolean matchesTokenVersion(Claims claims, UserDetails userDetails) {
        // Sin una versión de la cuenta cargada no se puede validar una sesión o recuperación.
        if (!(userDetails instanceof AccountUserDetails account)) return false;
        Integer version = claims.get("tv", Integer.class);
        // Solo las sesiones antiguas sin tv pertenecen a la versión 0.
        if (version == null && "recovery".equals(claims.get("purpose", String.class))) return false;
        return account.getTokenVersion() == (version == null ? 0 : version);
    }

    // La huella cambia al guardar un nuevo hash bcrypt, invalidando todos los tokens anteriores.
    private String credentialFingerprint(String passwordHash) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(passwordHash.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }

    /**
     * Generates a SecretKey from the secret string used for signing the JWT tokens.
     *
     * @return a SecretKey for JWT signing
     */
    public SecretKey getKey() {
        byte[] keyBytes = secret.getBytes(StandardCharsets.UTF_8);
        return Keys.hmacShaKeyFor(keyBytes);
    }
}
