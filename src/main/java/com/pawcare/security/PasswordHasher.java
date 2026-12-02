package com.pawcare.security;

import org.mindrot.jbcrypt.BCrypt;

/**
 * Utilitaire de hachage et de vérification de mots de passe via BCrypt.
 */
public final class PasswordHasher {

    private static final int BCRYPT_COST = 10;

    private PasswordHasher() {
    }

    public static String hash(String rawPassword) {
        if (rawPassword == null || rawPassword.isBlank()) {
            throw new IllegalArgumentException("Le mot de passe ne doit pas être vide.");
        }
        return BCrypt.hashpw(rawPassword, BCrypt.gensalt(BCRYPT_COST));
    }

    public static boolean verify(String rawPassword, String storedHash) {
        if (rawPassword == null || rawPassword.isEmpty() || storedHash == null || storedHash.isBlank()) {
            return false;
        }
        try {
            return BCrypt.checkpw(rawPassword, storedHash);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
