package com.pawcare.dao;

import com.pawcare.exception.DataAccessException;
import com.pawcare.model.User;
import com.pawcare.security.UserRole;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Unit tests use JDBC proxies; they verify DAO behavior, not MySQL SQL execution. */
class UserDaoTest {
    private static final LocalDateTime CREATED_AT = LocalDateTime.of(2026, 1, 2, 3, 4, 5);

    @Test
    void findsUserByIdAndMapsNullablePhoneRoleAndDatetime() {
        FakeDatabase database = new FakeDatabase();
        database.rows.put(12L, row(12L, "Nadia", "Ben Salem", "nadia@example.test", "bcrypt-hash",
                null, "VETERINARIAN", true, Timestamp.valueOf(CREATED_AT)));
        UserDao dao = dao(database);

        Optional<User> found = dao.findById(12L);

        assertTrue(found.isPresent());
        assertEquals(12L, found.get().id());
        assertEquals("nadia@example.test", found.get().email());
        assertEquals("bcrypt-hash", found.get().passwordHash());
        assertNull(found.get().phone());
        assertEquals(UserRole.VETERINARIAN, found.get().role());
        assertEquals(CREATED_AT, found.get().createdAt());
        assertTrue(database.preparedSql.get(0).contains("WHERE id = ?"));
        assertEquals(12L, database.boundParameters.get(0).get(1));
        assertTrue(database.allStatementsWerePrepared);
    }

    @Test
    void absentIdAndEmailAreRepresentedAsEmptyOptional() {
        FakeDatabase database = new FakeDatabase();
        UserDao dao = dao(database);

        assertTrue(dao.findById(900L).isEmpty());
        assertTrue(dao.findByEmail("missing@example.test").isEmpty());
        assertFalse(dao.existsByEmail("missing@example.test"));
        assertTrue(database.allStatementsWerePrepared);
    }

    @Test
    void findsAndChecksEmailUsingPreparedStatements() {
        FakeDatabase database = new FakeDatabase();
        database.rows.put(4L, row(4L, "Mina", "Ali", "mina@example.test", "hash", "+21600000000",
                "OWNER", true, Timestamp.valueOf(CREATED_AT)));
        UserDao dao = dao(database);

        assertEquals("Mina", dao.findByEmail("mina@example.test").orElseThrow().firstName());
        assertTrue(dao.existsByEmail("mina@example.test"));
        assertTrue(database.preparedSql.stream().allMatch(sql -> sql.contains("WHERE email = ?")));
        assertEquals("mina@example.test", database.boundParameters.get(0).get(1));
    }

    @Test
    void createsUserAndReturnsGeneratedIdAndDatabaseTimestamp() {
        FakeDatabase database = new FakeDatabase();
        UserDao dao = dao(database);
        User toCreate = new User(null, "Sami", "Haddad", "sami@example.test", "bcrypt-only-hash",
                null, UserRole.OWNER, true, null);

        User created = dao.create(toCreate);

        assertEquals(101L, created.id());
        assertEquals("sami@example.test", created.email());
        assertNull(created.phone());
        assertEquals(UserRole.OWNER, created.role());
        assertEquals(Timestamp.valueOf(CREATED_AT).toLocalDateTime(), created.createdAt());
        assertTrue(database.preparedSql.stream().allMatch(sql -> !sql.isBlank()));
        assertTrue(database.allStatementsWerePrepared);
        assertEquals(1, database.commits.get());
        assertEquals(0, database.rollbacks.get());
        assertTrue(database.connectionClosed.get());
        assertFalse(database.preparedSql.stream().anyMatch(sql -> sql.contains("bcrypt-only-hash")));
    }

    @Test
    void createUsesExplicitTimestampWhenProvidedAndRejectsPersistedInput() {
        FakeDatabase database = new FakeDatabase();
        UserDao dao = dao(database);
        User input = new User(null, "Sami", "Haddad", "sami@example.test", "hash", "123",
                UserRole.OWNER, true, CREATED_AT);

        User created = dao.create(input);

        assertEquals(CREATED_AT, created.createdAt());
        assertTrue(database.preparedSql.get(0).contains("created_at"));
        assertThrows(IllegalArgumentException.class, () -> dao.create(new User(9L, "Sami", "Haddad",
                "sami@example.test", "hash", null, UserRole.OWNER, true, CREATED_AT)));
    }

    @Test
    void updateChangesOnlyProfileAndActiveFieldsAndReturnsEmptyForMissingId() {
        FakeDatabase database = new FakeDatabase();
        database.rows.put(8L, row(8L, "Old", "Name", "old@example.test", "stored-hash", "111",
                "OWNER", true, Timestamp.valueOf(CREATED_AT)));
        UserDao dao = dao(database);
        User changes = new User(8L, "New", "Name", "new@example.test", "must-not-overwrite-hash", "222",
                UserRole.ADMIN, false, CREATED_AT);

        User updated = dao.update(changes).orElseThrow();

        assertEquals("new@example.test", updated.email());
        assertEquals("222", updated.phone());
        assertFalse(updated.active());
        assertEquals("stored-hash", updated.passwordHash());
        assertEquals(UserRole.OWNER, updated.role());
        assertTrue(database.preparedSql.stream().filter(sql -> sql.startsWith("UPDATE users"))
                .noneMatch(sql -> sql.contains("password_hash") || sql.contains("role =")));

        assertTrue(dao.update(new User(999L, "Missing", "User", "missing@example.test", "hash", null,
                UserRole.OWNER, true, CREATED_AT)).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> dao.update(new User(null, "New", "User",
                "new@example.test", "hash", null, UserRole.OWNER, true, null)));
    }

    @Test
    void reportsJdbcFailureSeparatelyFromMissingUserAndDoesNotExposePasswordHash() {
        FakeDatabase database = new FakeDatabase();
        database.failQueries = true;
        UserDao dao = dao(database);

        DataAccessException error = assertThrows(DataAccessException.class, () -> dao.findById(1L));

        assertEquals("Échec d'une requête JDBC.", error.getMessage());
        assertInstanceOf(SQLException.class, error.getCause());
        assertFalse(error.getMessage().contains("bcrypt"));
    }

    private static UserDao dao(FakeDatabase database) {
        return new UserDao(new JdbcExecutor(database::openConnection));
    }

    private static LinkedHashMap<String, Object> row(long id, String firstName, String lastName, String email,
                                                       String passwordHash, String phone, String role, boolean active,
                                                       Timestamp createdAt) {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("first_name", firstName);
        row.put("last_name", lastName);
        row.put("email", email);
        row.put("password_hash", passwordHash);
        row.put("phone", phone);
        row.put("role", role);
        row.put("active", active);
        row.put("created_at", createdAt);
        return row;
    }

    private static final class FakeDatabase {
        private final Map<Long, LinkedHashMap<String, Object>> rows = new LinkedHashMap<>();
        private final List<String> preparedSql = new ArrayList<>();
        private final List<Map<Integer, Object>> boundParameters = new ArrayList<>();
        private final AtomicInteger commits = new AtomicInteger();
        private final AtomicInteger rollbacks = new AtomicInteger();
        private final AtomicBoolean connectionClosed = new AtomicBoolean();
        private long nextId = 101L;
        private boolean autoCommit = true;
        private boolean failQueries;
        private boolean allStatementsWerePrepared = true;

        private Connection openConnection() {
            connectionClosed.set(false);
            return proxy(Connection.class, (proxy, method, args) -> switch (method.getName()) {
                case "prepareStatement" -> {
                    preparedSql.add((String) args[0]);
                    yield preparedStatement((String) args[0]);
                }
                case "createStatement" -> {
                    allStatementsWerePrepared = false;
                    throw new AssertionError("DAO must not create a plain Statement");
                }
                case "getAutoCommit" -> autoCommit;
                case "setAutoCommit" -> { autoCommit = (boolean) args[0]; yield null; }
                case "commit" -> { commits.incrementAndGet(); yield null; }
                case "rollback" -> { rollbacks.incrementAndGet(); yield null; }
                case "close" -> { connectionClosed.set(true); yield null; }
                case "isClosed" -> connectionClosed.get();
                default -> defaultValue(method.getReturnType());
            });
        }

        private PreparedStatement preparedStatement(String sql) {
            Map<Integer, Object> parameters = new LinkedHashMap<>();
            boundParameters.add(parameters);
            return proxy(PreparedStatement.class, (proxy, method, args) -> switch (method.getName()) {
                case "setString", "setLong", "setBoolean", "setTimestamp", "setObject" -> {
                    parameters.put((Integer) args[0], args[1]); yield null;
                }
                case "setNull" -> { parameters.put((Integer) args[0], null); yield null; }
                case "executeQuery" -> {
                    if (failQueries) throw new SQLException("planned JDBC failure");
                    yield resultSet(query(sql, parameters));
                }
                case "executeUpdate" -> executeUpdate(sql, parameters);
                case "getGeneratedKeys" -> resultSet(List.of(row(nextId - 1, null, null, null, null,
                        null, null, false, null)));
                case "close" -> null;
                default -> defaultValue(method.getReturnType());
            });
        }

        private List<LinkedHashMap<String, Object>> query(String sql, Map<Integer, Object> parameters) {
            List<LinkedHashMap<String, Object>> result = new ArrayList<>();
            if (sql.contains("WHERE id = ?")) {
                LinkedHashMap<String, Object> row = rows.get(((Number) parameters.get(1)).longValue());
                if (row != null) result.add(new LinkedHashMap<>(row));
            } else if (sql.contains("WHERE email = ?")) {
                String email = (String) parameters.get(1);
                for (LinkedHashMap<String, Object> row : rows.values()) {
                    if (email.equalsIgnoreCase((String) row.get("email"))) {
                        if (sql.startsWith("SELECT 1")) {
                            LinkedHashMap<String, Object> exists = new LinkedHashMap<>();
                            exists.put("1", 1);
                            result.add(exists);
                            break;
                        }
                        result.add(new LinkedHashMap<>(row));
                    }
                }
            }
            return result;
        }

        private int executeUpdate(String sql, Map<Integer, Object> parameters) throws SQLException {
            if (sql.startsWith("INSERT INTO users")) {
                long id = nextId++;
                Timestamp createdAt = parameters.containsKey(8)
                        ? (Timestamp) parameters.get(8)
                        : Timestamp.valueOf(CREATED_AT);
                rows.put(id, row(id, (String) parameters.get(1), (String) parameters.get(2),
                        (String) parameters.get(3), (String) parameters.get(4), (String) parameters.get(5),
                        (String) parameters.get(6), (boolean) parameters.get(7), createdAt));
                return 1;
            }
            if (sql.startsWith("UPDATE users")) {
                long id = ((Number) parameters.get(6)).longValue();
                LinkedHashMap<String, Object> row = rows.get(id);
                if (row == null) return 0;
                row.put("first_name", parameters.get(1));
                row.put("last_name", parameters.get(2));
                row.put("email", parameters.get(3));
                row.put("phone", parameters.get(4));
                row.put("active", parameters.get(5));
                return 1;
            }
            throw new SQLException("Unexpected prepared update in test fixture.");
        }

        private ResultSet resultSet(List<LinkedHashMap<String, Object>> resultRows) {
            AtomicInteger cursor = new AtomicInteger(-1);
            AtomicBoolean lastWasNull = new AtomicBoolean();
            return proxy(ResultSet.class, (proxy, method, args) -> switch (method.getName()) {
                case "next" -> cursor.incrementAndGet() < resultRows.size();
                case "getString", "getLong", "getBoolean", "getTimestamp", "getObject" -> {
                    LinkedHashMap<String, Object> current = resultRows.get(cursor.get());
                    Object value;
                    if (args[0] instanceof Integer columnIndex) {
                        value = new ArrayList<>(current.values()).get(columnIndex - 1);
                    } else {
                        value = current.get((String) args[0]);
                    }
                    lastWasNull.set(value == null);
                    if (method.getName().equals("getLong")) yield value == null ? 0L : ((Number) value).longValue();
                    if (method.getName().equals("getBoolean")) yield value != null && (boolean) value;
                    yield value;
                }
                case "wasNull" -> lastWasNull.get();
                case "close" -> null;
                default -> defaultValue(method.getReturnType());
            });
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive() || type == void.class) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0F;
        if (type == double.class) return 0D;
        return null;
    }
}
