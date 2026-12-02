package com.pawcare.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pawcare.config.AppConfig;
import com.pawcare.exception.ApiException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Génération et validation de jetons Bearer signés en HMAC-SHA256.
 * Format compact : base64url(header).base64url(payload).base64url(signature).
 */
public class TokenService {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder BASE64_URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder BASE64_URL_DECODER = Base64.getUrlDecoder();
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String HEADER_B64 = BASE64_URL_ENCODER.encodeToString(
            "{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));

    private final byte[] secretKeyBytes;
    private final long ttlSeconds;
    private final Clock clock;

    public TokenService() {
        this(AppConfig.getInstance(), Clock.systemUTC());
    }

    public TokenService(AppConfig config, Clock clock) {
        Objects.requireNonNull(config, "config ne doit pas être null");
        String secret = config.getAuthSecret();
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                    "Secret HMAC absent. Configurez PAWCARE_AUTH_SECRET ou -Dpawcare.auth.secret.");
        }
        this.secretKeyBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (this.secretKeyBytes.length < 32) {
            throw new IllegalStateException("Le secret HMAC doit contenir au moins 32 octets UTF-8.");
        }
        this.ttlSeconds = config.getAuthTokenTtlMinutes() * 60L;
        this.clock = Objects.requireNonNull(clock, "clock ne doit pas être null");
    }

    public String generateToken(long userId, UserRole role) {
        if (userId <= 0) {
            throw new IllegalArgumentException("userId doit être strictement positif.");
        }
        Objects.requireNonNull(role, "role ne doit pas être null");

        long issuedAt = clock.instant().getEpochSecond();
        long expiresAt = issuedAt + ttlSeconds;

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sub", userId);
        payload.put("role", role.name());
        payload.put("iat", issuedAt);
        payload.put("exp", expiresAt);

        try {
            String payloadJson = OBJECT_MAPPER.writeValueAsString(payload);
            String payloadB64 = BASE64_URL_ENCODER.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
            String signingInput = HEADER_B64 + "." + payloadB64;
            byte[] signature = computeHmac(signingInput);
            String signatureB64 = BASE64_URL_ENCODER.encodeToString(signature);
            return signingInput + "." + signatureB64;
        } catch (Exception ex) {
            throw new IllegalStateException("Impossible de générer le jeton d'authentification.", ex);
        }
    }

    public AuthenticatedUser verifyToken(String token) {
        if (token == null || token.isBlank()) {
            throw ApiException.unauthorized("Jeton d'authentification manquant.");
        }

        String[] parts = token.trim().split("\\.");
        if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty() || parts[2].isEmpty()) {
            throw ApiException.unauthorized("Format de jeton d'authentification invalide.");
        }

        if (!HEADER_B64.equals(parts[0])) {
            throw ApiException.unauthorized("En-tête de jeton non supporté.");
        }

        byte[] providedSignature;
        try {
            providedSignature = BASE64_URL_DECODER.decode(parts[2]);
        } catch (IllegalArgumentException ex) {
            throw ApiException.unauthorized("Signature de jeton illisible.");
        }

        String signingInput = parts[0] + "." + parts[1];
        byte[] expectedSignature = computeHmac(signingInput);

        if (!MessageDigest.isEqual(expectedSignature, providedSignature)) {
            throw ApiException.unauthorized("Signature de jeton invalide.");
        }

        Map<String, Object> claims = parsePayload(parts[1]);
        long userId = extractPositiveLong(claims.get("sub"), "Identifiant utilisateur invalide dans le jeton.");
        UserRole role = extractRole(claims.get("role"));
        long exp = extractPositiveLong(claims.get("exp"), "Expiration invalide dans le jeton.");

        Instant now = clock.instant();
        if (now.getEpochSecond() >= exp) {
            throw ApiException.unauthorized("Jeton d'authentification expiré.");
        }

        return new AuthenticatedUser(userId, role);
    }

    private Map<String, Object> parsePayload(String payloadB64) {
        try {
            byte[] decoded = BASE64_URL_DECODER.decode(payloadB64);
            return OBJECT_MAPPER.readValue(decoded, new TypeReference<>() {
            });
        } catch (Exception ex) {
            throw ApiException.unauthorized("Contenu du jeton invalide.");
        }
    }

    private static long extractPositiveLong(Object raw, String errorMessage) {
        if (!(raw instanceof Number number)) {
            throw ApiException.unauthorized(errorMessage);
        }
        long value = number.longValue();
        if (value <= 0) {
            throw ApiException.unauthorized(errorMessage);
        }
        return value;
    }

    private static UserRole extractRole(Object raw) {
        if (!(raw instanceof String roleName)) {
            throw ApiException.unauthorized("Rôle manquant dans le jeton.");
        }
        try {
            return UserRole.fromString(roleName);
        } catch (IllegalArgumentException ex) {
            throw ApiException.unauthorized("Rôle invalide dans le jeton.");
        }
    }

    private byte[] computeHmac(String signingInput) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secretKeyBytes, HMAC_ALGORITHM));
            return mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Erreur cryptographique HMAC-SHA256.", ex);
        }
    }
}
