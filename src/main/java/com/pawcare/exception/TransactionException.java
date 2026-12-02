package com.pawcare.exception;

import java.util.Objects;

/**
 * Échec d'une transaction. L'issue décrit ce qui est connu de l'appelant,
 * y compris lorsque le serveur ou la connexion ne permet pas de trancher.
 */
public final class TransactionException extends DataAccessException {
    public enum Outcome {
        NOT_COMMITTED,
        COMMITTED,
        UNKNOWN
    }

    private final Outcome outcome;

    public TransactionException(String message, Throwable cause, Outcome outcome) {
        super(message, cause);
        this.outcome = Objects.requireNonNull(outcome, "outcome");
    }

    public Outcome getOutcome() {
        return outcome;
    }
}
