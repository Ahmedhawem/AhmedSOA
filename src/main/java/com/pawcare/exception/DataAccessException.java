package com.pawcare.exception;

/** Signale une erreur technique survenue lors d'un accès JDBC. */
public class DataAccessException extends RuntimeException {
    public DataAccessException(String message, Throwable cause) {
        super(message, cause);
    }
}
