package com.pawcare.dao;

import com.pawcare.model.VeterinarianProfile;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Objects;
import java.util.Optional;

/** JDBC DAO for veterinarian-specific fields; account authorization and activation belong to services. */
public final class VeterinarianProfileDao {
    private static final String COLUMNS = "user_id, license_number, specialty, clinic_address, available";
    private static final String FIND_BY_USER_ID =
            "SELECT " + COLUMNS + " FROM veterinarian_profiles WHERE user_id = ?";
    private static final String FIND_ALL = "SELECT " + COLUMNS + " FROM veterinarian_profiles ORDER BY user_id";
    private static final String FIND_AVAILABLE_ACTIVE = """
            SELECT vp.user_id, vp.license_number, vp.specialty, vp.clinic_address, vp.available
            FROM veterinarian_profiles vp
            JOIN users u ON u.id = vp.user_id
            WHERE vp.available = TRUE AND u.active = TRUE AND u.role = 'VETERINARIAN'
            ORDER BY vp.specialty, vp.user_id
            """;
    private static final String FIND_BY_LICENSE =
            "SELECT " + COLUMNS + " FROM veterinarian_profiles WHERE license_number = ?";
    private static final String INSERT = """
            INSERT INTO veterinarian_profiles (user_id, license_number, specialty, clinic_address, available)
            VALUES (?, ?, ?, ?, ?)
            """;
    private static final String UPDATE = """
            UPDATE veterinarian_profiles
            SET license_number = ?, specialty = ?, clinic_address = ?, available = ?
            WHERE user_id = ?
            """;

    private final JdbcExecutor jdbc;

    public VeterinarianProfileDao(JdbcExecutor jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    /** Returns empty when there is no veterinarian profile for this user. */
    public Optional<VeterinarianProfile> findByUserId(long userId) {
        return jdbc.queryOne(FIND_BY_USER_ID, statement -> statement.setLong(1, userId),
                VeterinarianProfileDao::map);
    }

    /** Lists veterinarian profiles for the documented Admin review screen. */
    public java.util.List<VeterinarianProfile> findAll() {
        return jdbc.queryList(FIND_ALL, statement -> { }, VeterinarianProfileDao::map);
    }

    /** Public appointment directory: only active veterinarian accounts marked available. */
    public java.util.List<VeterinarianProfile> findAvailableActive() {
        return jdbc.queryList(FIND_AVAILABLE_ACTIVE, statement -> { }, VeterinarianProfileDao::map);
    }

    /** License numbers are unique in the schema; matching follows the MySQL column collation. */
    public Optional<VeterinarianProfile> findByLicenseNumber(String licenseNumber) {
        Objects.requireNonNull(licenseNumber, "licenseNumber");
        return jdbc.queryOne(FIND_BY_LICENSE, statement -> statement.setString(1, licenseNumber),
                VeterinarianProfileDao::map);
    }

    /**
     * Inserts a profile for an existing users row and reads back its persisted values.
     * user_id is both the primary key and users foreign key, so no ID is generated here.
     */
    public VeterinarianProfile create(VeterinarianProfile profile) {
        Objects.requireNonNull(profile, "profile");
        return jdbc.inTransaction(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(INSERT)) {
                bindProfile(statement, profile);
                if (statement.executeUpdate() != 1) {
                    throw new SQLException("L'insertion du profil vétérinaire n'a pas créé une ligne.");
                }
            }
            return findByUserId(connection, profile.userId()).orElseThrow(
                    () -> new SQLException("Le profil vétérinaire inséré est introuvable dans la transaction."));
        });
    }

    /**
     * Updates the profile's license, specialty, clinic address, and appointment availability.
     * The user ID remains fixed. Account activation is stored in users.active and is not changed here.
     */
    public Optional<VeterinarianProfile> update(VeterinarianProfile profile) {
        Objects.requireNonNull(profile, "profile");
        return jdbc.inTransaction(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(UPDATE)) {
                statement.setString(1, profile.licenseNumber());
                statement.setString(2, profile.specialty());
                setNullableString(statement, 3, profile.clinicAddress());
                statement.setBoolean(4, profile.available());
                statement.setLong(5, profile.userId());
                statement.executeUpdate();
            }
            // Reading back distinguishes a missing profile from a no-op update.
            return findByUserId(connection, profile.userId());
        });
    }

    private static Optional<VeterinarianProfile> findByUserId(Connection connection, long userId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(FIND_BY_USER_ID)) {
            statement.setLong(1, userId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? Optional.of(map(resultSet)) : Optional.empty();
            }
        }
    }

    private static void bindProfile(PreparedStatement statement, VeterinarianProfile profile) throws SQLException {
        statement.setLong(1, profile.userId());
        statement.setString(2, profile.licenseNumber());
        statement.setString(3, profile.specialty());
        setNullableString(statement, 4, profile.clinicAddress());
        statement.setBoolean(5, profile.available());
    }

    private static VeterinarianProfile map(ResultSet resultSet) throws SQLException {
        long userId = resultSet.getLong("user_id");
        if (resultSet.wasNull()) {
            throw new SQLException("La ligne veterinarian_profiles contient un user_id nul.");
        }
        boolean available = resultSet.getBoolean("available");
        if (resultSet.wasNull()) {
            throw new SQLException("La ligne veterinarian_profiles contient une disponibilité nulle.");
        }
        try {
            return new VeterinarianProfile(userId, resultSet.getString("license_number"),
                    resultSet.getString("specialty"), resultSet.getString("clinic_address"), available);
        } catch (NullPointerException | IllegalArgumentException ex) {
            throw new SQLException("La ligne veterinarian_profiles ne respecte pas les champs obligatoires.", ex);
        }
    }

    private static void setNullableString(PreparedStatement statement, int index, String value) throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.VARCHAR);
        } else {
            statement.setString(index, value);
        }
    }
}
