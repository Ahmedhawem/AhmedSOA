package com.pawcare.service;

import com.pawcare.dao.VaccinationDao;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.ValidationException;
import com.pawcare.model.Vaccination;

import java.util.List;
import java.util.Objects;

/** Business operations for vaccination history. */
public final class VaccinationService {
    private final VaccinationDao vaccinations;

    public VaccinationService(VaccinationDao vaccinations) {
        this.vaccinations = Objects.requireNonNull(vaccinations, "vaccinations");
    }

    /** Returns the vaccination or throws the existing not-found exception. */
    public Vaccination findById(long id) {
        requirePositiveId(id, "L'id de la vaccination doit être positif.");
        return vaccinations.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Vaccination introuvable."));
    }

    /** Returns vaccinations for an animal, using the DAO's medical-record join. */
    public List<Vaccination> findByAnimalId(long animalId) {
        requirePositiveId(animalId, "L'id de l'animal doit être positif.");
        return vaccinations.findByAnimalId(animalId);
    }

    /** Creates an immutable vaccination history entry. */
    public Vaccination create(Vaccination vaccination) {
        if (vaccination == null) {
            throw new ValidationException("La vaccination est obligatoire.");
        }
        requirePositiveId(vaccination.medicalRecordId(), "L'id du dossier médical doit être positif.");
        requirePositiveId(vaccination.veterinarianId(), "L'id du vétérinaire doit être positif.");
        requireText(vaccination.vaccineCode(), "Le code du vaccin est obligatoire.");
        requireText(vaccination.vaccineName(), "Le nom du vaccin est obligatoire.");
        if (vaccination.id() != null) {
            throw new ValidationException("Une nouvelle vaccination ne doit pas déjà avoir un id.");
        }
        return vaccinations.create(vaccination);
    }

    private static void requirePositiveId(long id, String message) {
        if (id <= 0) throw new ValidationException(message);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) throw new ValidationException(message);
    }
}
