package com.pawcare.dao;

import com.pawcare.model.Treatment;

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

/** JDBC DAO for treatment history; clinical authorization and appointment workflow belong to services. */
public final class TreatmentDao {
    private static final String COLUMNS = "id, medical_record_id, veterinarian_id, appointment_id, treatment_date, "
            + "diagnosis, medication, dosage, clinical_notes";
    private static final String FIND_BY_ID = "SELECT " + COLUMNS + " FROM treatments WHERE id = ?";
    private static final String FIND_BY_MEDICAL_RECORD_ID = """
            SELECT id, medical_record_id, veterinarian_id, appointment_id, treatment_date,
                   diagnosis, medication, dosage, clinical_notes
            FROM treatments
            WHERE medical_record_id = ?
            ORDER BY treatment_date DESC, id
            """;
    private static final String INSERT = """
            INSERT INTO treatments
                (medical_record_id, veterinarian_id, appointment_id, diagnosis, medication, dosage, clinical_notes)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String INSERT_WITH_DATE = """
            INSERT INTO treatments
                (medical_record_id, veterinarian_id, appointment_id, treatment_date,
                 diagnosis, medication, dosage, clinical_notes)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcExecutor jdbc;

    public TreatmentDao(JdbcExecutor jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    /** Returns empty when the primary key is absent. */
    public Optional<Treatment> findById(long id) {
        return jdbc.queryOne(FIND_BY_ID, statement -> statement.setLong(1, id), TreatmentDao::map);
    }

    /** Retrieves a treatment history through its schema foreign key. */
    public List<Treatment> findByMedicalRecordId(long medicalRecordId) {
        return jdbc.queryList(FIND_BY_MEDICAL_RECORD_ID,
                statement -> statement.setLong(1, medicalRecordId), TreatmentDao::map);
    }

    /** Inserts a treatment history entry and returns its generated ID and persisted values. */
    public Treatment create(Treatment treatment) {
        Objects.requireNonNull(treatment, "treatment");
        if (treatment.id() != null) {
            throw new IllegalArgumentException("Un nouveau traitement ne doit pas déjà avoir un id.");
        }

        return jdbc.inTransaction(connection -> {
            long id = insert(connection, treatment);
            return findById(connection, id).orElseThrow(
                    () -> new SQLException("Le traitement inséré est introuvable dans la transaction."));
        });
    }

    private static long insert(Connection connection, Treatment treatment) throws SQLException {
        boolean includeTreatmentDate = treatment.treatmentDate() != null;
        String sql = includeTreatmentDate ? INSERT_WITH_DATE : INSERT;
        try (PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, treatment.medicalRecordId());
            statement.setLong(2, treatment.veterinarianId());
            setNullableLong(statement, 3, treatment.appointmentId());
            int next = 4;
            if (includeTreatmentDate) {
                statement.setTimestamp(next++, Timestamp.valueOf(treatment.treatmentDate()));
            }
            statement.setString(next++, treatment.diagnosis());
            statement.setString(next++, treatment.medication());
            setNullableString(statement, next++, treatment.dosage(), Types.VARCHAR);
            setNullableString(statement, next, treatment.clinicalNotes(), Types.LONGVARCHAR);
            if (statement.executeUpdate() != 1) {
                throw new SQLException("L'insertion du traitement n'a pas créé exactement une ligne.");
            }
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("MySQL n'a pas retourné l'id généré pour le traitement.");
                }
                long id = keys.getLong(1);
                if (keys.wasNull()) {
                    throw new SQLException("MySQL a retourné un id de traitement nul.");
                }
                return id;
            }
        }
    }

    private static Optional<Treatment> findById(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(FIND_BY_ID)) {
            statement.setLong(1, id);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? Optional.of(map(resultSet)) : Optional.empty();
            }
        }
    }

    private static Treatment map(ResultSet resultSet) throws SQLException {
        long id = resultSet.getLong("id");
        if (resultSet.wasNull()) throw new SQLException("La ligne treatments contient un id nul.");
        long medicalRecordId = resultSet.getLong("medical_record_id");
        if (resultSet.wasNull()) throw new SQLException("La ligne treatments contient un medical_record_id nul.");
        long veterinarianId = resultSet.getLong("veterinarian_id");
        if (resultSet.wasNull()) throw new SQLException("La ligne treatments contient un veterinarian_id nul.");
        long rawAppointmentId = resultSet.getLong("appointment_id");
        Long appointmentId = resultSet.wasNull() ? null : rawAppointmentId;
        Timestamp treatmentDate = resultSet.getTimestamp("treatment_date");
        if (treatmentDate == null) throw new SQLException("La ligne treatments contient un treatment_date nul.");
        try {
            return new Treatment(id, medicalRecordId, veterinarianId, appointmentId,
                    treatmentDate.toLocalDateTime(), resultSet.getString("diagnosis"),
                    resultSet.getString("medication"), resultSet.getString("dosage"),
                    resultSet.getString("clinical_notes"));
        } catch (NullPointerException | IllegalArgumentException ex) {
            throw new SQLException("La ligne treatments ne respecte pas les champs obligatoires.", ex);
        }
    }

    private static void setNullableLong(PreparedStatement statement, int index, Long value) throws SQLException {
        if (value == null) statement.setNull(index, Types.BIGINT);
        else statement.setLong(index, value);
    }

    private static void setNullableString(PreparedStatement statement, int index, String value, int sqlType)
            throws SQLException {
        if (value == null) statement.setNull(index, sqlType);
        else statement.setString(index, value);
    }
}
