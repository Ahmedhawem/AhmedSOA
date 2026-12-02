package com.pawcare.model;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;

import com.pawcare.exception.ValidationException;

public record LostFoundReport(
        Long id,
        Long reporterId,
        ReportType reportType,
        String animalName,
        String speciesCode,
        String breedCode,
        String description,
        String photoPath,
        LocalDate eventDate,
        String location,
        String contactPhone,
        ReportStatus status,
        ModerationStatus moderationStatus,
        String moderationReason,
        Long moderatedBy,
        LocalDateTime moderatedAt,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public LostFoundReport {
        Objects.requireNonNull(reporterId, "reporterId");
        Objects.requireNonNull(reportType, "reportType");
        Objects.requireNonNull(speciesCode, "speciesCode");
        Objects.requireNonNull(breedCode, "breedCode");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(eventDate, "eventDate");
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(contactPhone, "contactPhone");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(moderationStatus, "moderationStatus");
        if (moderationStatus == ModerationStatus.REJECTED
                && (moderationReason == null || moderationReason.isBlank())) {
            throw new ValidationException("Un motif est obligatoire pour un signalement rejeté.");
        }
        if (id != null) {
            Objects.requireNonNull(createdAt, "createdAt");
            Objects.requireNonNull(updatedAt, "updatedAt");
        }
    }
}
