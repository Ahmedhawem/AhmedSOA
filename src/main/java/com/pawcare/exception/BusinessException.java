package com.pawcare.exception;

/** Base des erreurs métier destinées à être traduites par la couche d'exposition. */
public class BusinessException extends RuntimeException {
    public BusinessException(String message) {
        super(message);
    }

    public BusinessException(String message, Throwable cause) {
        super(message, cause);
    }
}
