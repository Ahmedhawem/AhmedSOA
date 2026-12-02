package com.pawcare.model;

import java.time.LocalDateTime;
import java.util.Objects;

public record Treatment(
        Long id,
        Long medicalRecordId,
        Long veterinarianId,
        Long appointmentId,
        LocalDateTime treatmentDate,
        String diagnosis,
        String medication,
        String dosage,
        String clinicalNotes) {

    public Treatment {
        Objects.requireNonNull(medicalRecordId, "medicalRecordId");
        Objects.requireNonNull(veterinarianId, "veterinarianId");
        Objects.requireNonNull(diagnosis, "diagnosis");
        Objects.requireNonNull(medication, "medication");
        if (id != null) {
            Objects.requireNonNull(treatmentDate, "treatmentDate");
        }
    }
}
