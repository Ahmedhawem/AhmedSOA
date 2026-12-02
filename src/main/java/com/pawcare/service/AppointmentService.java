package com.pawcare.service;

import com.pawcare.dao.AppointmentDao;
import com.pawcare.dao.AnimalDao;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.BusinessException;
import com.pawcare.exception.ConflictException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.TransactionException;
import com.pawcare.exception.ValidationException;
import com.pawcare.model.Appointment;
import com.pawcare.model.AppointmentStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.sql.Timestamp;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Business operations for veterinary appointments. */
public final class AppointmentService {
    private static final Duration SLOT_WINDOW = Duration.ofMinutes(30);
    private static final Duration OWNER_CANCELLATION_NOTICE = Duration.ofHours(24);

    private final JdbcExecutor jdbc;
    private final AppointmentDao appointments;
    private final AnimalDao animals;
    private final Clock clock;

    /** Both this service and its DAO must use the same JdbcExecutor instance. */
    public AppointmentService(JdbcExecutor jdbc, AppointmentDao appointments) {
        this(jdbc, appointments, Clock.systemDefaultZone());
    }

    AppointmentService(JdbcExecutor jdbc, AppointmentDao appointments, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.appointments = Objects.requireNonNull(appointments, "appointments");
        this.animals = new AnimalDao(jdbc);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public Appointment findById(long id) {
        requirePositiveId(id, "L'id du rendez-vous doit être positif.");
        return appointments.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Rendez-vous introuvable."));
    }

    /** Authorization to read another owner's appointments belongs to the API caller. */
    public List<Appointment> findByOwnerId(long ownerId) {
        requirePositiveId(ownerId, "L'id du propriétaire doit être positif.");
        return appointments.findByOwnerId(ownerId);
    }

    /** Authorization to read a veterinarian's appointments belongs to the API caller. */
    public List<Appointment> findByVeterinarianId(long veterinarianId) {
        requirePositiveId(veterinarianId, "L'id du vétérinaire doit être positif.");
        return appointments.findByVeterinarianId(veterinarianId);
    }

    /** Creates a future appointment request in PENDING state after checking current conflicts. */
    public Appointment create(Appointment appointment) {
        validateNewAppointment(appointment);
        return inBusinessTransaction(() -> {
            ensureNoAcceptedConflict(appointment.veterinarianId(), appointment.scheduledAt(), null);
            return appointments.create(appointment);
        });
    }

    /** Moves a pending request to ACCEPTED if the veterinarian's slot remains free. */
    public boolean accept(long id) {
        requirePositiveId(id, "L'id du rendez-vous doit être positif.");
        return inBusinessTransaction(() -> acceptWithinTransaction(id));
    }

    private boolean acceptWithinTransaction(long id) {
        // Lock order: veterinarian profile, animal row, then appointment row. Adoption
        // transfer also locks the animal before it checks or changes linked appointments.
        Appointment initial = getWithinTransaction(id);
        if (!appointments.lockVeterinarianProfile(initial.veterinarianId())) {
            throw new EntityNotFoundException("Profil vétérinaire introuvable.");
        }

        animals.findByIdForUpdate(initial.animalId())
                .orElseThrow(() -> new EntityNotFoundException("Animal du rendez-vous introuvable."));

        Appointment current = appointments.findByIdForUpdate(id)
                .orElseThrow(() -> new EntityNotFoundException("Rendez-vous introuvable."));
        if (current.veterinarianId() != initial.veterinarianId()) {
            throw new ConflictException("Le vétérinaire du rendez-vous a changé; réessayez l'opération.");
        }
        if (current.animalId() != initial.animalId()) {
            throw new ConflictException("L'animal du rendez-vous a changé; réessayez l'opération.");
        }
        requireStatus(current, Set.of(AppointmentStatus.PENDING));

        LocalDateTime from = current.scheduledAt().minus(SLOT_WINDOW);
        LocalDateTime to = current.scheduledAt().plus(SLOT_WINDOW);
        if (appointments.hasAcceptedAppointmentBetweenForUpdate(current.veterinarianId(), current.id(),
                Timestamp.valueOf(from), Timestamp.valueOf(to))) {
            throw new ConflictException("Le vétérinaire a déjà un rendez-vous accepté dans ce créneau.");
        }
        return updateStatus(current, AppointmentStatus.ACCEPTED, null);
    }

    /** Moves a pending request to REJECTED; Phase 1 requires a rejection reason. */
    public boolean reject(long id, String rejectionReason) {
        if (rejectionReason == null || rejectionReason.isBlank()) {
            throw new ValidationException("Un motif est obligatoire pour un rendez-vous refusé.");
        }
        return transition(id, Set.of(AppointmentStatus.PENDING), AppointmentStatus.REJECTED,
                rejectionReason, false);
    }

    /** Owner cancellation is permitted only at least 24 hours before the appointment. */
    public boolean cancelByOwner(long id) {
        return cancel(id, true);
    }

    /** Veterinarian cancellation has no documented 24-hour restriction. */
    public boolean cancelByVeterinarian(long id) {
        return cancel(id, false);
    }

    private boolean cancel(long id, boolean ownerCancellation) {
        requirePositiveId(id, "L'id du rendez-vous doit être positif.");
        return inBusinessTransaction(() -> {
            Appointment current = getWithinTransaction(id);
            requireStatus(current, Set.of(AppointmentStatus.PENDING, AppointmentStatus.ACCEPTED));
            if (ownerCancellation && current.scheduledAt().isBefore(now().plus(OWNER_CANCELLATION_NOTICE))) {
                throw new ConflictException("L'annulation par le propriétaire doit être faite au moins 24 heures avant le rendez-vous.");
            }
            return updateStatus(current, AppointmentStatus.CANCELLED, null);
        });
    }

    private boolean transition(long id, Set<AppointmentStatus> allowedFrom, AppointmentStatus target,
            String rejectionReason, boolean checkScheduleConflict) {
        requirePositiveId(id, "L'id du rendez-vous doit être positif.");
        return inBusinessTransaction(() -> {
            Appointment current = getWithinTransaction(id);
            requireStatus(current, allowedFrom);
            if (checkScheduleConflict) {
                ensureNoAcceptedConflict(current.veterinarianId(), current.scheduledAt(), current.id());
            }
            return updateStatus(current, target, rejectionReason);
        });
    }

    private boolean updateStatus(Appointment current, AppointmentStatus target, String rejectionReason) {
        if (!appointments.updateStatus(current.id(), current.status(), target, rejectionReason)) {
            throw new ConflictException("Le statut du rendez-vous a changé; réessayez l'opération.");
        }
        return true;
    }

    private Appointment getWithinTransaction(long id) {
        return appointments.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Rendez-vous introuvable."));
    }

    private static void requireStatus(Appointment current, Set<AppointmentStatus> allowed) {
        if (!allowed.contains(current.status())) {
            throw new ConflictException("Le statut actuel du rendez-vous ne permet pas cette opération.");
        }
    }

    private void ensureNoAcceptedConflict(long veterinarianId, LocalDateTime scheduledAt, Long ignoredId) {
        boolean conflict = appointments.findByVeterinarianId(veterinarianId).stream()
                .anyMatch(existing -> !Objects.equals(existing.id(), ignoredId)
                        && existing.status() == AppointmentStatus.ACCEPTED
                        && Duration.between(existing.scheduledAt(), scheduledAt).abs().compareTo(SLOT_WINDOW) < 0);
        if (conflict) {
            throw new ConflictException("Le vétérinaire a déjà un rendez-vous accepté dans ce créneau.");
        }
    }

    private void validateNewAppointment(Appointment appointment) {
        if (appointment == null) throw new ValidationException("Le rendez-vous est obligatoire.");
        requirePositiveId(appointment.animalId(), "L'id de l'animal doit être positif.");
        requirePositiveId(appointment.ownerId(), "L'id du propriétaire doit être positif.");
        requirePositiveId(appointment.veterinarianId(), "L'id du vétérinaire doit être positif.");
        if (appointment.reason().isBlank()) throw new ValidationException("Le motif du rendez-vous est obligatoire.");
        if (appointment.id() != null || appointment.status() != AppointmentStatus.PENDING
                || appointment.rejectionReason() != null) {
            throw new ValidationException("Un nouveau rendez-vous doit commencer au statut PENDING.");
        }
        if (!appointment.scheduledAt().isAfter(now())) {
            throw new ValidationException("Un rendez-vous ne peut pas être demandé dans le passé.");
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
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

    private static void requirePositiveId(long id, String message) {
        if (id <= 0) throw new ValidationException(message);
    }
}
