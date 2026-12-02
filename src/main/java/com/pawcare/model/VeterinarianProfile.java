package com.pawcare.model;

import java.util.Objects;

public record VeterinarianProfile(
        Long userId,
        String licenseNumber,
        String specialty,
        String clinicAddress,
        boolean available) {

    public VeterinarianProfile {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(licenseNumber, "licenseNumber");
        Objects.requireNonNull(specialty, "specialty");
    }
}
