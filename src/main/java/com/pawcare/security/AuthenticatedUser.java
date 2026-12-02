package com.pawcare.security;

/**
 * Identité authentifiée extraite d'un jeton Bearer validé côté serveur.
 */
public record AuthenticatedUser(long userId, UserRole role) {
}
