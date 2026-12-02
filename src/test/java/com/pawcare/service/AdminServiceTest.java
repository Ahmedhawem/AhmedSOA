package com.pawcare.service;

import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ValidationException;
import com.pawcare.security.UserRole;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Unit tests with JDBC proxies; these are not MySQL integration tests. */
class AdminServiceTest {
    @Test
    void veterinarianAccountAndProfileAreCreatedOnOneConnectionInactiveAndUnavailable() {
        FakeDb db = new FakeDb();
        var user = new AdminService(new JdbcExecutor(db::connection)).createVeterinarian(
                "Vet", "Person", "vet@example.test", "temporary-secret", null,
                "LIC-1", "General", null);

        assertEquals(100L, user.id());
        assertEquals(UserRole.VETERINARIAN, user.role());
        assertFalse(user.active());
        assertTrue(user.passwordHash().startsWith("$2a$"));
        assertEquals(1, db.connections);
        assertEquals(1, db.commits);
        assertEquals(0, db.rollbacks);
        assertEquals(false, db.profile.get("available"));
        assertEquals("LIC-1", db.profile.get("license_number"));
        assertEquals("VETERINARIAN", db.user.get("role"));
        assertEquals(false, db.user.get("active"));
    }

    @Test
    void invalidVeterinarianInputIsRejectedBeforeDatabaseAccess() {
        FakeDb db = new FakeDb();
        AdminService service = new AdminService(new JdbcExecutor(db::connection));
        assertThrows(ValidationException.class, () -> service.createVeterinarian(
                "", "Person", "vet@example.test", "password", null, "LIC", "General", null));
        assertEquals(0, db.connections);
    }

    private static final class FakeDb {
        final Map<String, Object> user = new LinkedHashMap<>();
        final Map<String, Object> profile = new LinkedHashMap<>();
        int connections;
        int commits;
        int rollbacks;
        long generatedId = 100;
        boolean autoCommit = true;

        Connection connection() {
            connections++;
            return proxy(Connection.class, (method, args) -> switch (method) {
                case "prepareStatement" -> statement((String) args[0]);
                case "getAutoCommit" -> autoCommit;
                case "setAutoCommit" -> { autoCommit = (boolean) args[0]; yield null; }
                case "commit" -> { commits++; yield null; }
                case "rollback" -> { rollbacks++; yield null; }
                default -> primitiveDefault(method);
            });
        }

        PreparedStatement statement(String sql) {
            Map<Integer, Object> values = new LinkedHashMap<>();
            return proxy(PreparedStatement.class, (method, args) -> {
                if (method.startsWith("set")) { values.put((Integer) args[0], args.length > 1 ? args[1] : null); return null; }
                if (method.equals("executeUpdate")) {
                    if (sql.startsWith("INSERT INTO users")) {
                        user.put("id", generatedId); user.put("first_name", values.get(1));
                        user.put("last_name", values.get(2)); user.put("email", values.get(3));
                        user.put("password_hash", values.get(4)); user.put("phone", values.get(5));
                        user.put("role", values.get(6)); user.put("active", values.get(7));
                        user.put("created_at", Timestamp.valueOf(LocalDateTime.of(2026, 1, 1, 12, 0)));
                        return 1;
                    }
                    if (sql.startsWith("INSERT INTO veterinarian_profiles")) {
                        profile.put("user_id", values.get(1)); profile.put("license_number", values.get(2));
                        profile.put("specialty", values.get(3)); profile.put("clinic_address", values.get(4));
                        profile.put("available", values.get(5)); return 1;
                    }
                    throw new AssertionError("Unexpected SQL update: " + sql);
                }
                if (method.equals("getGeneratedKeys")) return resultSet(List.of(Map.of("id", generatedId)));
                if (method.equals("executeQuery")) {
                    if (sql.contains("FROM users WHERE id = ?")) return resultSet(user.isEmpty() ? List.of() : List.of(user));
                    if (sql.contains("FROM veterinarian_profiles WHERE user_id = ?")) return resultSet(profile.isEmpty() ? List.of() : List.of(profile));
                    throw new AssertionError("Unexpected SQL query: " + sql);
                }
                return primitiveDefault(method);
            });
        }

        ResultSet resultSet(List<Map<String, Object>> rows) {
            int[] cursor = {-1}; boolean[] wasNull = {false};
            return proxy(ResultSet.class, (method, args) -> {
                if (method.equals("next")) return ++cursor[0] < rows.size();
                if (method.equals("wasNull")) return wasNull[0];
                if (method.startsWith("get")) {
                    Map<String, Object> row = rows.get(cursor[0]);
                    Object value = args[0] instanceof Integer index ? row.get("id") : row.get(args[0]);
                    wasNull[0] = value == null;
                    return switch (method) {
                        case "getLong" -> value == null ? 0L : ((Number) value).longValue();
                        case "getBoolean" -> Boolean.TRUE.equals(value);
                        case "getString" -> value == null ? null : String.valueOf(value);
                        default -> value;
                    };
                }
                return primitiveDefault(method);
            });
        }
    }

    @FunctionalInterface private interface Handler { Object invoke(String method, Object[] args) throws Throwable; }
    @SuppressWarnings("unchecked") private static <T> T proxy(Class<T> type, Handler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> handler.invoke(method.getName(), args == null ? new Object[0] : args));
    }
    private static Object primitiveDefault(String method) {
        return switch (method) { case "close", "setAutoCommit" -> null; case "next", "wasNull", "getAutoCommit" -> false;
            case "getLong" -> 0L; case "getInt", "executeUpdate" -> 0; default -> null; };
    }
}
