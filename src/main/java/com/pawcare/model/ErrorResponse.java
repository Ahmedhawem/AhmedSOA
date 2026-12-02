package com.pawcare.model;

import java.time.Instant;

/**
 * DTO homogène de réponse d'erreur JSON pour les endpoints REST.
 */
public record ErrorResponse(String timestamp, int status, String error, String message) {

    public static ErrorResponse of(int status, String error, String message) {
        return new ErrorResponse(Instant.now().toString(), status, error, message);
    }
}
