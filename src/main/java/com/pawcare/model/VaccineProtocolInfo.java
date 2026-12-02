package com.pawcare.model;

/**
 * Représentation immuable d'un protocole vaccinal issu du référentiel XML.
 */
public record VaccineProtocolInfo(
        String vaccineCode,
        String name,
        int recommendedAgeWeeks,
        int boosterIntervalMonths,
        boolean mandatory) {
}
