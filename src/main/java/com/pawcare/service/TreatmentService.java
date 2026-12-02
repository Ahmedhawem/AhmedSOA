package com.pawcare.service;

import com.pawcare.dao.AppointmentDao;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.dao.TreatmentDao;
import com.pawcare.exception.BusinessException;
import com.pawcare.exception.ConflictException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.TransactionException;
import com.pawcare.exception.ValidationException;
import com.pawcare.model.Appointment;
import com.pawcare.model.AppointmentStatus;
import com.pawcare.model.Treatment;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Business operations for treatment history. */
public final class TreatmentService {
    private final JdbcExecutor jdbc;
    private final TreatmentDao treatments;
    private final AppointmentDao appointments;

    /** Builds both DAOs with this executor so linked writes always share one transaction. */
    public TreatmentService(JdbcExecutor jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.treatments = new TreatmentDao(jdbc);
        this.appointments = new AppointmentDao(jdbc);
    }

    /** Returns the treatment or throws the existing not-found exception. */
    public Treatment findById(long id) {
        requirePositiveId(id, "L'id du traitement doit être positif.");
        return treatments.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Traitement introuvable."));
    }

    /** Returns treatments associated with a medical record. */
    public List<Treatment> findByMedicalRecordId(long medicalRecordId) {
        requirePositiveId(medicalRecordId, "L'id du dossier médical doit être positif.");
        return treatments.findByMedicalRecordId(medicalRecordId);
    }

    /** Creates a treatment history entry. */
    public Treatment create(Treatment treatment) {
        if (treatment == null) {
            throw new ValidationException("Le traitement est obligatoire.");
        }
        requirePositiveId(treatment.medicalRecordId(), "L'id du dossier médical doit être positif.");
        requirePositiveId(treatment.veterinarianId(), "L'id du vétérinaire doit être positif.");
        if (treatment.appointmentId() != null) {
            requirePositiveId(treatment.appointmentId(), "L'id du rendez-vous doit être positif.");
        }
        requireText(treatment.diagnosis(), "Le diagnostic est obligatoire.");
        requireText(treatment.medication(), "Le médicament est obligatoire.");
        if (treatment.id() != null) {
            throw new ValidationException("Un nouveau traitement ne doit pas déjà avoir un id.");
        }
        if (treatment.appointmentId() == null) {
            return treatments.create(treatment);
        }

        return inBusinessTransaction(() -> {
            Appointment appointment = appointments.findById(treatment.appointmentId())
                    .orElseThrow(() -> new EntityNotFoundException("Rendez-vous introuvable."));
            if (appointment.status() != AppointmentStatus.ACCEPTED) {
                throw new ConflictException("Un traitement lié ne peut clôturer qu'un rendez-vous ACCEPTED.");
            }

            Treatment created = treatments.create(treatment);
            if (!appointments.updateStatus(appointment.id(), AppointmentStatus.ACCEPTED,
                    AppointmentStatus.COMPLETED, null)) {
                throw new ConflictException("Le rendez-vous n'est plus ACCEPTED; le traitement n'a pas été enregistré.");
            }
            return created;
        });
    }

    private static void requirePositiveId(long id, String message) {
        if (id <= 0) throw new ValidationException(message);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) throw new ValidationException(message);
    }

    private <T> T inBusinessTransaction(Supplier<T> operation) {
        try {
            return jdbc.inTransaction(connection -> operation.get());
        } catch (TransactionException failure) {
            if (failure.getOutcome() == TransactionException.Outcome.NOT_COMMITTED
                    && failure.getCause() instanceof BusinessException businessFailure) {
                throw businessFailure;
            }
            throw failure;
        }
    }
}
