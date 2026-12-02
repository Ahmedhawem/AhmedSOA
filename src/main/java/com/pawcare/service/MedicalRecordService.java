package com.pawcare.service;

import com.pawcare.dao.MedicalRecordDao;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.ValidationException;
import com.pawcare.model.MedicalRecord;

import java.util.List;
import java.util.Objects;

/** Business operations for animal medical records. */
public final class MedicalRecordService {
    private final MedicalRecordDao medicalRecords;

    public MedicalRecordService(MedicalRecordDao medicalRecords) {
        this.medicalRecords = Objects.requireNonNull(medicalRecords, "medicalRecords");
    }

    /** Returns the medical record or throws the existing not-found exception. */
    public MedicalRecord findById(long id) {
        requirePositiveId(id, "L'id du dossier médical doit être positif.");
        return medicalRecords.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Dossier médical introuvable."));
    }

    /** Returns the medical record(s) associated with an animal. */
    public List<MedicalRecord> findByAnimalId(long animalId) {
        requirePositiveId(animalId, "L'id de l'animal doit être positif.");
        return medicalRecords.findByAnimalId(animalId);
    }

    /** Creates the initial medical record for an animal. */
    public MedicalRecord create(MedicalRecord record) {
        requireRecord(record);
        requirePositiveId(record.animalId(), "L'id de l'animal doit être positif.");
        if (record.id() != null) {
            throw new ValidationException("Un nouveau dossier médical ne doit pas déjà avoir un id.");
        }
        return medicalRecords.create(record);
    }

    /** Updates clinical summary fields and returns the persisted record. */
    public MedicalRecord update(MedicalRecord record) {
        requireRecord(record);
        if (record.id() == null || record.id() <= 0) {
            throw new ValidationException("L'id du dossier médical doit être positif pour une mise à jour.");
        }
        requirePositiveId(record.animalId(), "L'id de l'animal doit être positif.");
        return medicalRecords.update(record)
                .orElseThrow(() -> new EntityNotFoundException("Dossier médical introuvable."));
    }

    private static void requireRecord(MedicalRecord record) {
        if (record == null) {
            throw new ValidationException("Le dossier médical est obligatoire.");
        }
    }

    private static void requirePositiveId(long id, String message) {
        if (id <= 0) {
            throw new ValidationException(message);
        }
    }
}
