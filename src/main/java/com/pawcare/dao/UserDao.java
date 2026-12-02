package com.pawcare.dao;

import com.pawcare.model.User;
import com.pawcare.security.UserRole;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.Objects;
import java.util.Optional;

/** JDBC DAO for the users table. Password values are accepted as hashes and never logged. */
public final class UserDao {
    private static final String USER_COLUMNS =
            "id, first_name, last_name, email, password_hash, phone, role, active, created_at";
    private static final String FIND_BY_ID = "SELECT " + USER_COLUMNS + " FROM users WHERE id = ?";
    private static final String FIND_ALL = "SELECT " + USER_COLUMNS + " FROM users ORDER BY id";
    private static final String FIND_BY_EMAIL = "SELECT " + USER_COLUMNS + " FROM users WHERE email = ?";
    private static final String EXISTS_BY_EMAIL = "SELECT 1 FROM users WHERE email = ?";
    private static final String INSERT_USER = """
            INSERT INTO users (first_name, last_name, email, password_hash, phone, role, active)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String INSERT_USER_WITH_CREATED_AT = """
            INSERT INTO users (first_name, last_name, email, password_hash, phone, role, active, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String UPDATE_USER = """
            UPDATE users
            SET first_name = ?, last_name = ?, email = ?, phone = ?, active = ?
            WHERE id = ?
            """;

    private final JdbcExecutor jdbc;

    public UserDao(JdbcExecutor jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    /** Returns an empty Optional when no row has the requested primary key. */
    public Optional<User> findById(long id) {
        return jdbc.queryOne(FIND_BY_ID, statement -> statement.setLong(1, id), UserDao::mapUser);
    }

    /** Lists user records for privileged administration; API responses must omit passwordHash. */
    public java.util.List<User> findAll() {
        return jdbc.queryList(FIND_ALL, statement -> { }, UserDao::mapUser);
    }

    /** Uses the database collation for email matching and returns empty when absent. */
    public Optional<User> findByEmail(String email) {
        Objects.requireNonNull(email, "email");
        return jdbc.queryOne(FIND_BY_EMAIL, statement -> statement.setString(1, email), UserDao::mapUser);
    }

    public boolean existsByEmail(String email) {
        Objects.requireNonNull(email, "email");
        return jdbc.queryOne(EXISTS_BY_EMAIL, statement -> statement.setString(1, email), resultSet -> true)
                .orElse(false);
    }

    /**
     * Inserts a new user and returns the stored row, including its generated ID and timestamp.
     * The database's unique email constraint remains authoritative for concurrent registrations.
     */
    public User create(User user) {
        Objects.requireNonNull(user, "user");
        if (user.id() != null) {
            throw new IllegalArgumentException("Un nouvel utilisateur ne doit pas déjà avoir un id.");
        }

        return jdbc.inTransaction(connection -> {
            long id = insert(connection, user);
            return findById(connection, id).orElseThrow(
                    () -> new SQLException("L'utilisateur inséré est introuvable dans la transaction."));
        });
    }

    /**
     * Updates the user's profile fields and active status. Role, password hash, ID and
     * creation time are intentionally not changed by this operation. Empty means no such ID.
     */
    public Optional<User> update(User user) {
        Objects.requireNonNull(user, "user");
        if (user.id() == null) {
            throw new IllegalArgumentException("Un utilisateur doit avoir un id pour être modifié.");
        }

        return jdbc.inTransaction(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(UPDATE_USER)) {
                statement.setString(1, user.firstName());
                statement.setString(2, user.lastName());
                statement.setString(3, user.email());
                setNullableString(statement, 4, user.phone());
                statement.setBoolean(5, user.active());
                statement.setLong(6, user.id());
                statement.executeUpdate();
            }
            // Read back even when executeUpdate reports zero changed columns: MySQL can
            // report zero for an unchanged row, which is different from an absent user.
            return findById(connection, user.id());
        });
    }

    private static long insert(Connection connection, User user) throws SQLException {
        boolean includeCreatedAt = user.createdAt() != null;
        String sql = includeCreatedAt ? INSERT_USER_WITH_CREATED_AT : INSERT_USER;
        try (PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, user.firstName());
            statement.setString(2, user.lastName());
            statement.setString(3, user.email());
            statement.setString(4, user.passwordHash());
            setNullableString(statement, 5, user.phone());
            statement.setString(6, user.role().name());
            statement.setBoolean(7, user.active());
            if (includeCreatedAt) {
                statement.setTimestamp(8, Timestamp.valueOf(user.createdAt()));
            }
            int inserted = statement.executeUpdate();
            if (inserted != 1) {
                throw new SQLException("L'insertion de l'utilisateur n'a pas créé exactement une ligne.");
            }
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("MySQL n'a pas retourné l'id généré pour l'utilisateur.");
                }
                long id = keys.getLong(1);
                if (keys.wasNull()) {
                    throw new SQLException("MySQL a retourné un id utilisateur nul.");
                }
                return id;
            }
        }
    }

    private static Optional<User> findById(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(FIND_BY_ID)) {
            statement.setLong(1, id);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? Optional.of(mapUser(resultSet)) : Optional.empty();
            }
        }
    }

    private static User mapUser(ResultSet resultSet) throws SQLException {
        try {
            long id = resultSet.getLong("id");
            if (resultSet.wasNull()) {
                throw new SQLException("La ligne users contient un id nul.");
            }
            Timestamp createdAt = resultSet.getTimestamp("created_at");
            if (createdAt == null) {
                throw new SQLException("La ligne users contient un created_at nul.");
            }
            String rawRole = resultSet.getString("role");
            UserRole role;
            try {
                role = UserRole.fromString(rawRole);
            } catch (IllegalArgumentException ex) {
                throw new SQLException("La ligne users contient un rôle invalide.", ex);
            }
            boolean active = resultSet.getBoolean("active");
            if (resultSet.wasNull()) {
                throw new SQLException("La ligne users contient un active nul.");
            }

            return new User(
                    id,
                    resultSet.getString("first_name"),
                    resultSet.getString("last_name"),
                    resultSet.getString("email"),
                    resultSet.getString("password_hash"),
                    resultSet.getString("phone"),
                    role,
                    active,
                    createdAt.toLocalDateTime());
        } catch (NullPointerException | IllegalArgumentException ex) {
            throw new SQLException("La ligne users ne respecte pas les champs obligatoires.", ex);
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
