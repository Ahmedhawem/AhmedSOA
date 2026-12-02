package com.pawcare.security;

/**
 * Rôles applicatifs reconnus côté serveur.
 */
public enum UserRole {
    OWNER,
    VETERINARIAN,
    ADMIN;

    public static UserRole fromString(String rawRole) {
        if (rawRole == null || rawRole.isBlank()) {
            throw new IllegalArgumentException("Rôle utilisateur manquant.");
        }
        try {
            return UserRole.valueOf(rawRole.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Rôle utilisateur invalide.");
        }
    }
}
