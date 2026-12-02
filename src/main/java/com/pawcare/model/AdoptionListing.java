package com.pawcare.model;

import java.time.LocalDateTime;
import java.util.Objects;

import com.pawcare.exception.ValidationException;

public record AdoptionListing(
        Long id,
        Long publisherId,
        Long animalId,
        String title,
        String animalName,
        String speciesCode,
        String breedCode,
        Integer ageMonths,
        Sex sex,
        String description,
        String city,
        String photoPath,
        AdoptionStatus adoptionStatus,
        ModerationStatus moderationStatus,
        String moderationReason,
        Long moderatedBy,
        LocalDateTime moderatedAt,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public AdoptionListing {
        Objects.requireNonNull(publisherId, "publisherId");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(animalName, "animalName");
        Objects.requireNonNull(speciesCode, "speciesCode");
        Objects.requireNonNull(breedCode, "breedCode");
        Objects.requireNonNull(sex, "sex");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(city, "city");
        Objects.requireNonNull(adoptionStatus, "adoptionStatus");
        Objects.requireNonNull(moderationStatus, "moderationStatus");
        if (ageMonths != null && ageMonths < 0) {
            throw new IllegalArgumentException("ageMonths ne peut pas être négatif.");
        }
        if (moderationStatus == ModerationStatus.REJECTED
                && (moderationReason == null || moderationReason.isBlank())) {
            throw new ValidationException("Un motif est obligatoire pour une annonce rejetée.");
        }
        if (id != null) {
            Objects.requireNonNull(createdAt, "createdAt");
            Objects.requireNonNull(updatedAt, "updatedAt");
        }
    }
}
