package com.pawcare.security;

import com.pawcare.config.AppConfig;
import com.pawcare.exception.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class TokenServiceTest {

    private static final Instant BASE_TIME = Instant.parse("2026-06-15T12:00:00Z");
    private String previousDbUser;
    private String previousDbPassword;

    @BeforeEach
    void configureDatabaseCredentials() {
        previousDbUser = System.getProperty("pawcare.db.user");
        previousDbPassword = System.getProperty("pawcare.db.password");
        System.setProperty("pawcare.db.user", "test-user");
        System.setProperty("pawcare.db.password", "test-password");
    }

    @AfterEach
    void restoreDatabaseCredentials() {
        restoreProperty("pawcare.db.user", previousDbUser);
        restoreProperty("pawcare.db.password", previousDbPassword);
    }

    private TokenService createService(Clock clock) {
        // Build a minimal AppConfig with a known secret
        return new TokenService(createTestConfig(), clock);
    }

    private static AppConfig createTestConfig() {
        // Set system properties temporarily for test
        System.setProperty("pawcare.auth.secret", "test-secret-at-least-16-bytes-long");
        System.setProperty("pawcare.auth.tokenTtlMinutes", "60");
        try {
            return AppConfig.fromEnvironment();
        } finally {
            System.clearProperty("pawcare.auth.secret");
            System.clearProperty("pawcare.auth.tokenTtlMinutes");
        }
    }

    @Test
    void shouldGenerateAndVerifyValidToken() {
        Clock clock = Clock.fixed(BASE_TIME, ZoneOffset.UTC);
        TokenService service = createService(clock);

        String token = service.generateToken(42L, UserRole.OWNER);

        assertNotNull(token);
        String[] parts = token.split("\\.");
        assertEquals(3, parts.length, "Token must have 3 parts");

        AuthenticatedUser user = service.verifyToken(token);
        assertEquals(42L, user.userId());
        assertEquals(UserRole.OWNER, user.role());
    }

    @Test
    void shouldRejectMissingHmacSecret() {
        String previous = System.getProperty("pawcare.auth.secret");
        System.setProperty("pawcare.auth.secret", "");
        try {
            AppConfig config = AppConfig.fromEnvironment();
            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> new TokenService(config, Clock.fixed(BASE_TIME, ZoneOffset.UTC)));
            assertTrue(ex.getMessage().contains("Secret HMAC absent"));
        } finally {
            restoreProperty("pawcare.auth.secret", previous);
        }
    }

    @Test
    void shouldRejectInvalidShortHmacSecret() {
        String previous = System.getProperty("pawcare.auth.secret");
        System.setProperty("pawcare.auth.secret", "too-short");
        try {
            AppConfig config = AppConfig.fromEnvironment();
            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> new TokenService(config, Clock.fixed(BASE_TIME, ZoneOffset.UTC)));
            assertTrue(ex.getMessage().contains("32 octets"));
        } finally {
            restoreProperty("pawcare.auth.secret", previous);
        }
    }

    private static void restoreProperty(String key, String previousValue) {
        if (previousValue == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previousValue);
        }
    }

    @Test
    void shouldRejectTokenWithTamperedSignature() {
        Clock clock = Clock.fixed(BASE_TIME, ZoneOffset.UTC);
        TokenService service = createService(clock);

        String token = service.generateToken(1L, UserRole.ADMIN);
        // Tamper with the last character of the signature
        String tampered = token.substring(0, token.length() - 1) + (token.endsWith("A") ? "B" : "A");

        ApiException ex = assertThrows(ApiException.class, () -> service.verifyToken(tampered));
        assertEquals(401, ex.getStatus());
        assertTrue(ex.getMessage().toLowerCase().contains("signature"));
    }

    @Test
    void shouldRejectExpiredToken() {
        Clock issueClock = Clock.fixed(BASE_TIME, ZoneOffset.UTC);
        TokenService issueService = createService(issueClock);
        String token = issueService.generateToken(1L, UserRole.OWNER);

        // Advance clock past TTL (60 min + 1 second)
        Clock verifyClock = Clock.fixed(BASE_TIME.plus(Duration.ofMinutes(60).plusSeconds(1)), ZoneOffset.UTC);
        TokenService verifyService = createService(verifyClock);

        ApiException ex = assertThrows(ApiException.class, () -> verifyService.verifyToken(token));
        assertEquals(401, ex.getStatus());
        assertTrue(ex.getMessage().toLowerCase().contains("expir"));
    }

    @Test
    void shouldRejectNullEmptyOrMalformedTokens() {
        Clock clock = Clock.fixed(BASE_TIME, ZoneOffset.UTC);
        TokenService service = createService(clock);

        assertThrows(ApiException.class, () -> service.verifyToken(null));
        assertThrows(ApiException.class, () -> service.verifyToken(""));
        assertThrows(ApiException.class, () -> service.verifyToken("   "));
        assertThrows(ApiException.class, () -> service.verifyToken("only.two"));
        assertThrows(ApiException.class, () -> service.verifyToken("a.b.c.d"));
    }

    @Test
    void shouldRejectTokenWithWrongHeaderAlgorithm() {
        Clock clock = Clock.fixed(BASE_TIME, ZoneOffset.UTC);
        TokenService service = createService(clock);

        String token = service.generateToken(1L, UserRole.OWNER);
        // Replace the header part with something else
        String[] parts = token.split("\\.");
        String wrongHeader = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes());
        String tampered = wrongHeader + "." + parts[1] + "." + parts[2];

        ApiException ex = assertThrows(ApiException.class, () -> service.verifyToken(tampered));
        assertEquals(401, ex.getStatus());
    }

    @Test
    void shouldRejectTokenSignedWithDifferentSecret() {
        Clock clock = Clock.fixed(BASE_TIME, ZoneOffset.UTC);
        TokenService service1 = createService(clock);
        String token = service1.generateToken(1L, UserRole.OWNER);

        // Create a service with a different secret
        System.setProperty("pawcare.auth.secret", "completely-different-secret-key-used");
        System.setProperty("pawcare.auth.tokenTtlMinutes", "60");
        try {
            TokenService service2 = new TokenService(AppConfig.fromEnvironment(), clock);
            ApiException ex = assertThrows(ApiException.class, () -> service2.verifyToken(token));
            assertEquals(401, ex.getStatus());
        } finally {
            System.clearProperty("pawcare.auth.secret");
            System.clearProperty("pawcare.auth.tokenTtlMinutes");
        }
    }

    @Test
    void shouldPreserveAllRoles() {
        Clock clock = Clock.fixed(BASE_TIME, ZoneOffset.UTC);
        TokenService service = createService(clock);

        for (UserRole role : UserRole.values()) {
            String token = service.generateToken(99L, role);
            AuthenticatedUser user = service.verifyToken(token);
            assertEquals(role, user.role());
            assertEquals(99L, user.userId());
        }
    }
}
