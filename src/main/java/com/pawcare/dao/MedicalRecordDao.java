package com.pawcare.dao;

import com.pawcare.model.MedicalRecord;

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

/** JDBC DAO for medical records; authorization and veterinary-care rules belong to services. */
public final class MedicalRecordDao {
    private static final String COLUMNS = "id, animal_id, allergies, chronic_conditions, blood_group, updated_at";
    private static final String FIND_BY_ID = "SELECT " + COLUMNS + " FROM medical_records WHERE id = ?";
    private static final String FIND_BY_ANIMAL_ID =
            "SELECT " + COLUMNS + " FROM medical_records WHERE animal_id = ?";
    private static final String INSERT = """
            INSERT INTO medical_records (animal_id, allergies, chronic_conditions, blood_group)
            VALUES (?, ?, ?, ?)
            """;
    private static final String UPDATE = """
            UPDATE medical_records
            SET allergies = ?, chronic_conditions = ?, blood_group = ?
            WHERE id = ?
            """;

    private final JdbcExecutor jdbc;

    public MedicalRecordDao(JdbcExecutor jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    /** Returns empty when the primary key is absent. */
    public Optional<MedicalRecord> findById(long id) {
        return jdbc.queryOne(FIND_BY_ID, statement -> statement.setLong(1, id), MedicalRecordDao::map);
    }

    /** The schema permits at most one record per animal; a list matches the requested lookup contract. */
    public List<MedicalRecord> findByAnimalId(long animalId) {
        return jdbc.queryList(FIND_BY_ANIMAL_ID, statement -> statement.setLong(1, animalId), MedicalRecordDao::map);
    }

    /** Inserts the animal's initial medical record and returns its generated ID and stored timestamp. */
    public MedicalRecord create(MedicalRecord record) {
        Objects.requireNonNull(record, "record");
        if (record.id() != null) {
            throw new IllegalArgumentException("Un nouveau dossier médical ne doit pas déjà avoir un id.");
        }

        return jdbc.inTransaction(connection -> {
            long id = insert(connection, record);
            return findById(connection, id).orElseThrow(
                    () -> new SQLException("Le dossier médical inséré est introuvable dans la transaction."));
        });
    }

    /**
     * Updates clinical summary fields only. The record ID, animal association, and
     * updated_at timestamp remain controlled by the row identity and MySQL.
     */
    public Optional<MedicalRecord> update(MedicalRecord record) {
        Objects.requireNonNull(record, "record");
        if (record.id() == null) {
            throw new IllegalArgumentException("Un dossier médical doit avoir un id pour être modifié.");
        }

        return jdbc.inTransaction(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(UPDATE)) {
                setNullableString(statement, 1, record.allergies(), Types.LONGVARCHAR);
                setNullableString(statement, 2, record.chronicConditions(), Types.LONGVARCHAR);
                setNullableString(statement, 3, record.bloodGroup(), Types.VARCHAR);
                statement.setLong(4, record.id());
                statement.executeUpdate();
            }
            // Read back even for an unchanged update, and distinguish it from a missing ID.
            return findById(connection, record.id());
        });
    }

    private static long insert(Connection connection, MedicalRecord record) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(INSERT, Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, record.animalId());
            setNullableString(statement, 2, record.allergies(), Types.LONGVARCHAR);
            setNullableString(statement, 3, record.chronicConditions(), Types.LONGVARCHAR);
            setNullableString(statement, 4, record.bloodGroup(), Types.VARCHAR);
            if (statement.executeUpdate() != 1) {
                throw new SQLException("L'insertion du dossier médical n'a pas créé exactement une ligne.");
            }
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("MySQL n'a pas retourné l'id généré pour le dossier médical.");
                }
                long id = keys.getLong(1);
                if (keys.wasNull()) {
                    throw new SQLException("MySQL a retourné un id de dossier médical nul.");
                }
                return id;
            }
        }
    }

    private static Optional<MedicalRecord> findById(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(FIND_BY_ID)) {
            statement.setLong(1, id);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? Optional.of(map(resultSet)) : Optional.empty();
            }
        }
    }

    private static MedicalRecord map(ResultSet resultSet) throws SQLException {
        long id = resultSet.getLong("id");
        if (resultSet.wasNull()) {
            throw new SQLException("La ligne medical_records contient un id nul.");
        }
        long animalId = resultSet.getLong("animal_id");
        if (resultSet.wasNull()) {
            throw new SQLException("La ligne medical_records contient un animal_id nul.");
        }
        Timestamp updatedAt = resultSet.getTimestamp("updated_at");
        if (updatedAt == null) {
            throw new SQLException("La ligne medical_records contient un updated_at nul.");
        }
        return new MedicalRecord(id, animalId, resultSet.getString("allergies"),
                resultSet.getString("chronic_conditions"), resultSet.getString("blood_group"),
                updatedAt.toLocalDateTime());
    }

    private static void setNullableString(PreparedStatement statement, int index, String value, int sqlType)
            throws SQLException {
        if (value == null) statement.setNull(index, sqlType);
        else statement.setString(index, value);
    }
}
