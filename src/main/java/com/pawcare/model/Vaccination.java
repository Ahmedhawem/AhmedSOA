package com.pawcare.model;

import java.time.LocalDate;
import java.util.Objects;

public record Vaccination(
        Long id,
        Long medicalRecordId,
        Long veterinarianId,
        String vaccineCode,
        String vaccineName,
        LocalDate administeredDate,
        LocalDate nextDueDate,
        String batchNumber) {

    public Vaccination {
        Objects.requireNonNull(medicalRecordId, "medicalRecordId");
        Objects.requireNonNull(veterinarianId, "veterinarianId");
        Objects.requireNonNull(vaccineCode, "vaccineCode");
        Objects.requireNonNull(vaccineName, "vaccineName");
        Objects.requireNonNull(administeredDate, "administeredDate");
        if (nextDueDate != null && !nextDueDate.isAfter(administeredDate)) {
            throw new IllegalArgumentException("nextDueDate doit être postérieure à administeredDate.");
        }
    }
}
