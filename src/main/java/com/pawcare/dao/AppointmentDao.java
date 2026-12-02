package com.pawcare.dao;

import com.pawcare.exception.ValidationException;
import com.pawcare.model.Appointment;
import com.pawcare.model.AppointmentStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** JDBC DAO for appointments. Actor authorization and scheduling policy belong to services. */
public final class AppointmentDao {
    private static final String COLUMNS = "id, animal_id, owner_id, veterinarian_id, scheduled_at, reason, "
            + "status, rejection_reason, created_at, updated_at";
    private static final String FIND_BY_ID = "SELECT " + COLUMNS + " FROM appointments WHERE id = ?";
    private static final String FIND_BY_ID_FOR_UPDATE = FIND_BY_ID + " FOR UPDATE";
    private static final String FIND_BY_OWNER =
            "SELECT " + COLUMNS + " FROM appointments WHERE owner_id = ? ORDER BY scheduled_at, id";
    private static final String FIND_BY_VETERINARIAN =
            "SELECT " + COLUMNS + " FROM appointments WHERE veterinarian_id = ? ORDER BY scheduled_at, id";
    private static final String LOCK_VETERINARIAN_PROFILE =
            "SELECT user_id FROM veterinarian_profiles WHERE user_id = ? FOR UPDATE";
    private static final String FIND_ACCEPTED_CONFLICT_FOR_UPDATE = """
            SELECT id FROM appointments
            WHERE veterinarian_id = ? AND status = 'ACCEPTED' AND id <> ?
              AND scheduled_at > ? AND scheduled_at < ?
            LIMIT 1 FOR UPDATE
            """;
    private static final String INSERT = """
            INSERT INTO appointments (animal_id, owner_id, veterinarian_id, scheduled_at, reason)
            VALUES (?, ?, ?, ?, ?)
            """;
    private static final String UPDATE_STATUS = """
            UPDATE appointments
            SET status = ?, rejection_reason = ?
            WHERE id = ? AND status = ?
            """;
    private static final String HAS_FUTURE_ACCEPTED_FOR_ANIMAL = """
            SELECT id FROM appointments
            WHERE animal_id = ? AND status = 'ACCEPTED' AND scheduled_at > CURRENT_TIMESTAMP
            LIMIT 1 FOR UPDATE
            """;
    private static final String CANCEL_PENDING_FOR_ANIMAL_OWNER = """
            UPDATE appointments SET status = 'CANCELLED'
            WHERE animal_id = ? AND owner_id = ? AND status = 'PENDING'
            """;

    private final JdbcExecutor jdbc;

    public AppointmentDao(JdbcExecutor jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    /** Returns empty when the primary key is absent. */
    public Optional<Appointment> findById(long id) {
        return jdbc.queryOne(FIND_BY_ID, statement -> statement.setLong(1, id), AppointmentDao::map);
    }

    /** Current locking read for a target appointment within a shared transaction. */
    public Optional<Appointment> findByIdForUpdate(long id) {
        return jdbc.queryOne(FIND_BY_ID_FOR_UPDATE, statement -> statement.setLong(1, id), AppointmentDao::map);
    }

    /** Locks the stable veterinarian row used to serialize schedule acceptance. */
    public boolean lockVeterinarianProfile(long veterinarianId) {
        return jdbc.queryOne(LOCK_VETERINARIAN_PROFILE, statement -> statement.setLong(1, veterinarianId),
                resultSet -> resultSet.getLong("user_id")).isPresent();
    }

    /** Current locking read for an accepted appointment strictly inside the supplied time bounds. */
    public boolean hasAcceptedAppointmentBetweenForUpdate(long veterinarianId, long excludedAppointmentId,
            Timestamp fromExclusive, Timestamp toExclusive) {
        Objects.requireNonNull(fromExclusive, "fromExclusive");
        Objects.requireNonNull(toExclusive, "toExclusive");
        return jdbc.queryOne(FIND_ACCEPTED_CONFLICT_FOR_UPDATE, statement -> {
            statement.setLong(1, veterinarianId);
            statement.setLong(2, excludedAppointmentId);
            statement.setTimestamp(3, fromExclusive);
            statement.setTimestamp(4, toExclusive);
        }, resultSet -> resultSet.getLong("id")).isPresent();
    }

    /** Checks the documented adoption restriction in the current transaction. */
    public boolean hasFutureAcceptedForAnimal(long animalId) {
        if (!jdbc.isTransactionActive()) throw new IllegalStateException("Cette vérification doit être transactionnelle.");
        return jdbc.queryOne(HAS_FUTURE_ACCEPTED_FOR_ANIMAL,
                statement -> statement.setLong(1, animalId), rs -> rs.getLong("id")).isPresent();
    }

    /** Cancels pending appointments left by the former owner during an adoption transfer. */
    public int cancelPendingForAnimalAndOwner(long animalId, long ownerId) {
        return jdbc.update(CANCEL_PENDING_FOR_ANIMAL_OWNER, statement -> {
            statement.setLong(1, animalId);
            statement.setLong(2, ownerId);
        });
    }

    /** Lists the appointments requested by an owner. Authorization is enforced by the service. */
    public List<Appointment> findByOwnerId(long ownerId) {
        return jdbc.queryList(FIND_BY_OWNER, statement -> statement.setLong(1, ownerId), AppointmentDao::map);
    }

    /** Lists appointments assigned to a veterinarian; veterinarian IDs are users.id values. */
    public List<Appointment> findByVeterinarianId(long veterinarianId) {
        return jdbc.queryList(FIND_BY_VETERINARIAN,
                statement -> statement.setLong(1, veterinarianId), AppointmentDao::map);
    }

    /** Creates a new PENDING request and reads back its generated ID and database timestamps. */
    public Appointment create(Appointment appointment) {
        Objects.requireNonNull(appointment, "appointment");
        if (appointment.id() != null) {
            throw new IllegalArgumentException("Un nouveau rendez-vous ne doit pas déjà avoir un id.");
        }
        if (appointment.status() != AppointmentStatus.PENDING || appointment.rejectionReason() != null) {
            throw new IllegalArgumentException("Un nouveau rendez-vous doit être au statut PENDING.");
        }

        return jdbc.inTransaction(connection -> {
            long id = insert(connection, appointment);
            return findById(connection, id).orElseThrow(
                    () -> new SQLException("Le rendez-vous inséré est introuvable dans la transaction."));
        });
    }

    /**
     * Atomically transitions a request only when its current status matches expectedStatus.
     * Supports the documented edges PENDING -> ACCEPTED/REJECTED/CANCELLED and
     * ACCEPTED -> CANCELLED/COMPLETED. Authorization, cancellation timing, availability,
     * and treatment checks remain service responsibilities. False means absent or stale status.
     */
    public boolean updateStatus(long id, AppointmentStatus expectedStatus, AppointmentStatus targetStatus,
                                String rejectionReason) {
        Objects.requireNonNull(expectedStatus, "expectedStatus");
        Objects.requireNonNull(targetStatus, "targetStatus");
        if (!isAllowedTransition(expectedStatus, targetStatus)) {
            throw new IllegalArgumentException("Transition de statut de rendez-vous non autorisée.");
        }
        if (targetStatus == AppointmentStatus.REJECTED
                && (rejectionReason == null || rejectionReason.isBlank())) {
            throw new ValidationException("Un motif est obligatoire pour un rendez-vous refusé.");
        }

        return jdbc.update(UPDATE_STATUS, statement -> {
            statement.setString(1, targetStatus.name());
            setNullableString(statement, 2, targetStatus == AppointmentStatus.REJECTED ? rejectionReason : null);
            statement.setLong(3, id);
            statement.setString(4, expectedStatus.name());
        }) == 1;
    }

    private static boolean isAllowedTransition(AppointmentStatus from, AppointmentStatus to) {
        return switch (from) {
            case PENDING -> to == AppointmentStatus.ACCEPTED
                    || to == AppointmentStatus.REJECTED
                    || to == AppointmentStatus.CANCELLED;
            case ACCEPTED -> to == AppointmentStatus.CANCELLED || to == AppointmentStatus.COMPLETED;
            case REJECTED, CANCELLED, COMPLETED -> false;
        };
    }

    private static long insert(Connection connection, Appointment appointment) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(INSERT, Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, appointment.animalId());
            statement.setLong(2, appointment.ownerId());
            statement.setLong(3, appointment.veterinarianId());
            statement.setTimestamp(4, Timestamp.valueOf(appointment.scheduledAt()));
            statement.setString(5, appointment.reason());
            if (statement.executeUpdate() != 1) {
                throw new SQLException("L'insertion du rendez-vous n'a pas créé exactement une ligne.");
            }
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("MySQL n'a pas retourné l'id généré pour le rendez-vous.");
                }
                long id = keys.getLong(1);
                if (keys.wasNull()) {
                    throw new SQLException("MySQL a retourné un id de rendez-vous nul.");
                }
                return id;
            }
        }
    }

    private static Optional<Appointment> findById(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(FIND_BY_ID)) {
            statement.setLong(1, id);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? Optional.of(map(resultSet)) : Optional.empty();
            }
        }
    }

    private static Appointment map(ResultSet resultSet) throws SQLException {
        long id = resultSet.getLong("id");
        if (resultSet.wasNull()) throw new SQLException("La ligne appointments contient un id nul.");
        long animalId = resultSet.getLong("animal_id");
        if (resultSet.wasNull()) throw new SQLException("La ligne appointments contient un animal_id nul.");
        long ownerId = resultSet.getLong("owner_id");
        if (resultSet.wasNull()) throw new SQLException("La ligne appointments contient un owner_id nul.");
        long veterinarianId = resultSet.getLong("veterinarian_id");
        if (resultSet.wasNull()) throw new SQLException("La ligne appointments contient un veterinarian_id nul.");

        Timestamp scheduledAt = resultSet.getTimestamp("scheduled_at");
        Timestamp createdAt = resultSet.getTimestamp("created_at");
        Timestamp updatedAt = resultSet.getTimestamp("updated_at");
        if (scheduledAt == null || createdAt == null || updatedAt == null) {
            throw new SQLException("La ligne appointments contient un timestamp obligatoire nul.");
        }

        AppointmentStatus status;
        try {
            status = AppointmentStatus.valueOf(resultSet.getString("status"));
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new SQLException("La ligne appointments contient un statut invalide.", ex);
        }
        try {
            return new Appointment(id, animalId, ownerId, veterinarianId, scheduledAt.toLocalDateTime(),
                    resultSet.getString("reason"), status, resultSet.getString("rejection_reason"),
                    createdAt.toLocalDateTime(), updatedAt.toLocalDateTime());
        } catch (ValidationException | NullPointerException | IllegalArgumentException ex) {
            throw new SQLException("La ligne appointments ne respecte pas les champs obligatoires.", ex);
        }
    }

    private static void setNullableString(PreparedStatement statement, int index, String value) throws SQLException {
        if (value == null) statement.setNull(index, Types.VARCHAR);
        else statement.setString(index, value);
    }
}
