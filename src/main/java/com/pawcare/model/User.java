package com.pawcare.model;

import com.pawcare.security.UserRole;
import com.pawcare.exception.ValidationException;

import java.time.LocalDateTime;
import java.util.Objects;

/** Représente une ligne de la table users. Le mot de passe est toujours un hash BCrypt. */
public record User(
        Long id,
        String firstName,
        String lastName,
        String email,
        String passwordHash,
        String phone,
        UserRole role,
        boolean active,
        LocalDateTime createdAt) {

    public User {
        Objects.requireNonNull(firstName, "firstName");
        Objects.requireNonNull(lastName, "lastName");
        Objects.requireNonNull(email, "email");
        Objects.requireNonNull(passwordHash, "passwordHash");
        Objects.requireNonNull(role, "role");
        if (id != null) {
            Objects.requireNonNull(createdAt, "createdAt");
        }
    }

    @Override
    public String toString() {
        return "User[id=" + id + ", firstName=" + firstName + ", lastName=" + lastName
                + ", email=" + email + ", passwordHash=[REDACTED], phone=" + phone
                + ", role=" + role + ", active=" + active + ", createdAt=" + createdAt + "]";
    }
}
