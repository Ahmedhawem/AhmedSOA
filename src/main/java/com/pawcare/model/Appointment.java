package com.pawcare.model;

import java.time.LocalDateTime;
import java.util.Objects;

import com.pawcare.exception.ValidationException;

public record Appointment(
        Long id,
        Long animalId,
        Long ownerId,
        Long veterinarianId,
        LocalDateTime scheduledAt,
        String reason,
        AppointmentStatus status,
        String rejectionReason,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public Appointment {
        Objects.requireNonNull(animalId, "animalId");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(veterinarianId, "veterinarianId");
        Objects.requireNonNull(scheduledAt, "scheduledAt");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(status, "status");
        if (status == AppointmentStatus.REJECTED && (rejectionReason == null || rejectionReason.isBlank())) {
            throw new ValidationException("Un motif est obligatoire pour un rendez-vous refusé.");
        }
        if (id != null) {
            Objects.requireNonNull(createdAt, "createdAt");
            Objects.requireNonNull(updatedAt, "updatedAt");
        }
    }
}
