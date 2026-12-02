package com.pawcare.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PasswordHasherTest {

    @Test
    void shouldHashAndVerifyPassword() {
        String raw = "MySecret123!";
        String hash = PasswordHasher.hash(raw);

        assertNotNull(hash);
        assertTrue(hash.startsWith("$2a$"));
        assertTrue(PasswordHasher.verify(raw, hash));
    }

    @Test
    void shouldRejectWrongPassword() {
        String hash = PasswordHasher.hash("CorrectPassword");
        assertFalse(PasswordHasher.verify("WrongPassword", hash));
    }

    @Test
    void shouldRejectNullOrBlankInputs() {
        assertThrows(IllegalArgumentException.class, () -> PasswordHasher.hash(null));
        assertThrows(IllegalArgumentException.class, () -> PasswordHasher.hash("   "));
        assertFalse(PasswordHasher.verify(null, "$2a$10$something"));
        assertFalse(PasswordHasher.verify("", "$2a$10$something"));
        assertFalse(PasswordHasher.verify("pass", null));
        assertFalse(PasswordHasher.verify("pass", "not-a-bcrypt-hash"));
    }

    @Test
    void shouldGenerateDifferentHashesForSamePassword() {
        String raw = "SamePassword";
        String h1 = PasswordHasher.hash(raw);
        String h2 = PasswordHasher.hash(raw);
        assertNotEquals(h1, h2, "BCrypt hashes must include random salt");
        assertTrue(PasswordHasher.verify(raw, h1));
        assertTrue(PasswordHasher.verify(raw, h2));
    }
}
