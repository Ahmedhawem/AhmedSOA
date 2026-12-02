package com.pawcare.model;

import java.time.LocalDateTime;
import java.util.Objects;

public record MedicalRecord(
        Long id,
        Long animalId,
        String allergies,
        String chronicConditions,
        String bloodGroup,
        LocalDateTime updatedAt) {

    public MedicalRecord {
        Objects.requireNonNull(animalId, "animalId");
        if (id != null) {
            Objects.requireNonNull(updatedAt, "updatedAt");
        }
    }
}
