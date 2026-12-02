package com.pawcare.model;

import com.pawcare.security.UserRole;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UserTest {
    @Test
    void toStringDoesNotExposePasswordHash() {
        User user = new User(4L, "A", "B", "a@pawcare.local", "bcrypt-secret-hash",
                null, UserRole.OWNER, true, LocalDateTime.parse("2026-01-01T10:00:00"));

        assertTrue(user.toString().contains("[REDACTED]"));
        assertFalse(user.toString().contains("bcrypt-secret-hash"));
    }
}
