package com.pawcare.exception;

/**
 * Exception levée lorsqu'un code espèce demandé n'existe pas dans le référentiel XML.
 */
public class SpeciesNotFoundException extends RuntimeException {

    public SpeciesNotFoundException(String speciesCode) {
        super("Espèce introuvable : " + speciesCode);
    }
}
