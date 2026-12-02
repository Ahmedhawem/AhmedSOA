package com.pawcare.model;

import java.time.LocalDateTime;
import java.util.Objects;

public record AdoptionRequest(
        Long id,
        Long listingId,
        Long requesterId,
        String motivationMessage,
        AdoptionRequestStatus status,
        String responseNote,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public AdoptionRequest {
        Objects.requireNonNull(listingId, "listingId");
        Objects.requireNonNull(requesterId, "requesterId");
        Objects.requireNonNull(motivationMessage, "motivationMessage");
        Objects.requireNonNull(status, "status");
        if (id != null) {
            Objects.requireNonNull(createdAt, "createdAt");
            Objects.requireNonNull(updatedAt, "updatedAt");
        }
    }
}
