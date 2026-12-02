package com.pawcare.exception;

/**
 * Exception levée lors d'une erreur de chargement, de validation XSD ou d'interrogation XPath du catalogue XML.
 */
public class CatalogException extends RuntimeException {

    public CatalogException(String message) {
        super(message);
    }

    public CatalogException(String message, Throwable cause) {
        super(message, cause);
    }
}
