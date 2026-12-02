package com.pawcare.dao;

import com.pawcare.model.Vaccination;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** JDBC DAO for vaccination history. Catalog validation and veterinary authorization belong to services. */
public final class VaccinationDao {
    private static final String COLUMNS =
            "id, medical_record_id, veterinarian_id, vaccine_code, vaccine_name, administered_date, next_due_date, batch_number";
    private static final String FIND_BY_ID = "SELECT " + COLUMNS + " FROM vaccinations WHERE id = ?";
    private static final String FIND_BY_ANIMAL_ID = """
            SELECT v.id, v.medical_record_id, v.veterinarian_id, v.vaccine_code, v.vaccine_name,
                   v.administered_date, v.next_due_date, v.batch_number
            FROM vaccinations v
            JOIN medical_records mr ON mr.id = v.medical_record_id
            WHERE mr.animal_id = ?
            ORDER BY v.administered_date DESC, v.id
            """;
    private static final String INSERT = """
            INSERT INTO vaccinations
                (medical_record_id, veterinarian_id, vaccine_code, vaccine_name,
                 administered_date, next_due_date, batch_number)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcExecutor jdbc;

    public VaccinationDao(JdbcExecutor jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    /** Returns empty when the primary key is absent. */
    public Optional<Vaccination> findById(long id) {
        return jdbc.queryOne(FIND_BY_ID, statement -> statement.setLong(1, id), VaccinationDao::map);
    }

    /** Finds vaccination history through medical_records.animal_id. */
    public List<Vaccination> findByAnimalId(long animalId) {
        return jdbc.queryList(FIND_BY_ANIMAL_ID, statement -> statement.setLong(1, animalId), VaccinationDao::map);
    }

    /** Inserts an immutable history entry and reads back its generated ID and stored values. */
    public Vaccination create(Vaccination vaccination) {
        Objects.requireNonNull(vaccination, "vaccination");
        if (vaccination.id() != null) {
            throw new IllegalArgumentException("Une nouvelle vaccination ne doit pas déjà avoir un id.");
        }

        return jdbc.inTransaction(connection -> {
            long id = insert(connection, vaccination);
            return findById(connection, id).orElseThrow(
                    () -> new SQLException("La vaccination insérée est introuvable dans la transaction."));
        });
    }

    private static long insert(Connection connection, Vaccination vaccination) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(INSERT, Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, vaccination.medicalRecordId());
            statement.setLong(2, vaccination.veterinarianId());
            statement.setString(3, vaccination.vaccineCode());
            statement.setString(4, vaccination.vaccineName());
            statement.setDate(5, Date.valueOf(vaccination.administeredDate()));
            setNullableDate(statement, 6, vaccination.nextDueDate());
            setNullableString(statement, 7, vaccination.batchNumber());
            if (statement.executeUpdate() != 1) {
                throw new SQLException("L'insertion de la vaccination n'a pas créé exactement une ligne.");
            }
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("MySQL n'a pas retourné l'id généré pour la vaccination.");
                }
                long id = keys.getLong(1);
                if (keys.wasNull()) {
                    throw new SQLException("MySQL a retourné un id de vaccination nul.");
                }
                return id;
            }
        }
    }

    private static Optional<Vaccination> findById(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(FIND_BY_ID)) {
            statement.setLong(1, id);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? Optional.of(map(resultSet)) : Optional.empty();
            }
        }
    }

    private static Vaccination map(ResultSet resultSet) throws SQLException {
        long id = resultSet.getLong("id");
        if (resultSet.wasNull()) throw new SQLException("La ligne vaccinations contient un id nul.");
        long medicalRecordId = resultSet.getLong("medical_record_id");
        if (resultSet.wasNull()) throw new SQLException("La ligne vaccinations contient un medical_record_id nul.");
        long veterinarianId = resultSet.getLong("veterinarian_id");
        if (resultSet.wasNull()) throw new SQLException("La ligne vaccinations contient un veterinarian_id nul.");

        Date administeredDate = resultSet.getDate("administered_date");
        if (administeredDate == null) {
            throw new SQLException("La ligne vaccinations contient un administered_date nul.");
        }
        Date nextDueDate = resultSet.getDate("next_due_date");
        try {
            return new Vaccination(id, medicalRecordId, veterinarianId,
                    resultSet.getString("vaccine_code"), resultSet.getString("vaccine_name"),
                    administeredDate.toLocalDate(), nextDueDate == null ? null : nextDueDate.toLocalDate(),
                    resultSet.getString("batch_number"));
        } catch (NullPointerException | IllegalArgumentException ex) {
            throw new SQLException("La ligne vaccinations ne respecte pas les champs obligatoires.", ex);
        }
    }

    private static void setNullableDate(PreparedStatement statement, int index, java.time.LocalDate value)
            throws SQLException {
        if (value == null) statement.setNull(index, Types.DATE);
        else statement.setDate(index, Date.valueOf(value));
    }

    private static void setNullableString(PreparedStatement statement, int index, String value) throws SQLException {
        if (value == null) statement.setNull(index, Types.VARCHAR);
        else statement.setString(index, value);
    }
}
