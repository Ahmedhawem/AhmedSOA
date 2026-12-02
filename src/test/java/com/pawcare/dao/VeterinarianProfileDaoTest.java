package com.pawcare.dao;

import com.pawcare.exception.DataAccessException;
import com.pawcare.model.VeterinarianProfile;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** JDBC proxy unit tests: these verify DAO behavior, not execution against MySQL. */
class VeterinarianProfileDaoTest {

    @Test
    void findByUserIdMapsProfileAndBindsIdentifier() {
        FakeDb db = new FakeDb();
        db.rows.put(15L, row(15, "LIC-15", "General", null, true));

        VeterinarianProfile profile = dao(db).findByUserId(15).orElseThrow();

        assertEquals(new VeterinarianProfile(15L, "LIC-15", "General", null, true), profile);
        assertEquals(15L, db.parameters.get(0).get(1));
        assertTrue(db.sql.get(0).contains("WHERE user_id = ?"));
        assertTrue(db.allPrepared);
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementClosed.get());
        assertTrue(db.resultSetClosed.get());
    }

    @Test
    void findByLicenseNumberMapsNullableClinicAddressAndFalseAvailability() {
        FakeDb db = new FakeDb();
        db.rows.put(16L, row(16, "LIC-16", "Surgery", "12 Clinic Road", false));

        VeterinarianProfile profile = dao(db).findByLicenseNumber("LIC-16").orElseThrow();

        assertEquals(new VeterinarianProfile(16L, "LIC-16", "Surgery", "12 Clinic Road", false), profile);
        assertEquals("LIC-16", db.parameters.get(0).get(1));
        assertTrue(db.sql.get(0).contains("WHERE license_number = ?"));
    }

    @Test
    void lookupsReturnEmptyWhenMissing() {
        VeterinarianProfileDao dao = dao(new FakeDb());
        assertTrue(dao.findByUserId(100).isEmpty());
        assertTrue(dao.findByLicenseNumber("missing").isEmpty());
    }

    @Test
    void publicAppointmentDirectoryFiltersUnavailableAndInactiveAccountsInSql() {
        FakeDb db = new FakeDb();

        assertTrue(dao(db).findAvailableActive().isEmpty());

        assertTrue(db.sql.get(0).contains("JOIN users u ON u.id = vp.user_id"));
        assertTrue(db.sql.get(0).contains("vp.available = TRUE"));
        assertTrue(db.sql.get(0).contains("u.active = TRUE"));
        assertTrue(db.sql.get(0).contains("u.role = 'VETERINARIAN'"));
    }

    @Test
    void createBindsAllColumnsIncludingNullAndReadsBackSuppliedPrimaryKey() {
        FakeDb db = new FakeDb();
        VeterinarianProfile input = new VeterinarianProfile(21L, "LIC-21", "Dentistry", null, true);

        VeterinarianProfile created = dao(db).create(input);

        assertEquals(input, created);
        assertEquals(21L, db.parameters.get(0).get(1));
        assertEquals("LIC-21", db.parameters.get(0).get(2));
        assertEquals("Dentistry", db.parameters.get(0).get(3));
        assertNull(db.parameters.get(0).get(4));
        assertEquals(Types.VARCHAR, db.nullTypes.get(0));
        assertEquals(true, db.parameters.get(0).get(5));
        assertTrue(db.sql.get(0).startsWith("INSERT INTO veterinarian_profiles"));
        assertEquals(1, db.commits.get());
        assertTrue(db.connectionClosed.get());
        assertTrue(db.allPrepared);
    }

    @Test
    void updateChangesProfileFieldsButKeepsUserIdAndReturnsStoredRow() {
        FakeDb db = new FakeDb();
        db.rows.put(31L, row(31, "LIC-old", "General", "Old address", true));
        VeterinarianProfile updated = new VeterinarianProfile(31L, "LIC-new", "Cardiology", null, false);

        assertEquals(updated, dao(db).update(updated).orElseThrow());

        assertEquals("LIC-new", db.rows.get(31L).get("license_number"));
        assertEquals("Cardiology", db.rows.get(31L).get("specialty"));
        assertNull(db.rows.get(31L).get("clinic_address"));
        assertEquals(false, db.rows.get(31L).get("available"));
        assertEquals(31L, db.parameters.get(0).get(5));
        assertTrue(db.sql.get(0).contains("WHERE user_id = ?"));
        assertFalse(db.sql.get(0).contains("SET user_id"));
        assertEquals(1, db.commits.get());
    }

    @Test
    void updateReturnsEmptyWhenProfileDoesNotExist() {
        FakeDb db = new FakeDb();
        assertTrue(dao(db).update(new VeterinarianProfile(41L, "LIC-41", "General", null, true)).isEmpty());
    }

    @Test
    void jdbcFailureIsWrappedAndResourcesAreClosed() {
        FakeDb db = new FakeDb();
        db.failQueries = true;

        DataAccessException error = assertThrows(DataAccessException.class, () -> dao(db).findByUserId(1));

        assertEquals("Échec d'une requête JDBC.", error.getMessage());
        assertInstanceOf(SQLException.class, error.getCause());
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementClosed.get());
    }

    @Test
    void createFailureRollsBackAndClosesConnection() {
        FakeDb db = new FakeDb();
        db.failUpdates = true;

        assertThrows(RuntimeException.class,
                () -> dao(db).create(new VeterinarianProfile(50L, "LIC-50", "General", null, true)));
        assertEquals(1, db.rollbacks.get());
        assertEquals(0, db.commits.get());
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementClosed.get());
    }

    private static VeterinarianProfileDao dao(FakeDb db) {
        return new VeterinarianProfileDao(new JdbcExecutor(db::connection));
    }

    private static LinkedHashMap<String, Object> row(long userId, String license, String specialty,
            String address, boolean available) {
        LinkedHashMap<String, Object> values = new LinkedHashMap<>();
        values.put("user_id", userId);
        values.put("license_number", license);
        values.put("specialty", specialty);
        values.put("clinic_address", address);
        values.put("available", available);
        return values;
    }

    private static final class FakeDb {
        private final Map<Long, LinkedHashMap<String, Object>> rows = new LinkedHashMap<>();
        private final List<String> sql = new ArrayList<>();
        private final List<Map<Integer, Object>> parameters = new ArrayList<>();
        private final List<Integer> nullTypes = new ArrayList<>();
        private final AtomicBoolean connectionClosed = new AtomicBoolean();
        private final AtomicBoolean statementClosed = new AtomicBoolean();
        private final AtomicBoolean resultSetClosed = new AtomicBoolean();
        private final AtomicInteger commits = new AtomicInteger();
        private final AtomicInteger rollbacks = new AtomicInteger();
        private boolean autoCommit = true;
        private boolean failQueries;
        private boolean failUpdates;
        private boolean allPrepared = true;

        private Connection connection() {
            return proxy(Connection.class, (method, args) -> switch (method) {
                case "prepareStatement" -> {
                    sql.add((String) args[0]);
                    yield preparedStatement((String) args[0]);
                }
                case "createStatement" -> { allPrepared = false; throw new AssertionError("PreparedStatement required"); }
                case "getAutoCommit" -> autoCommit;
                case "setAutoCommit" -> { autoCommit = (boolean) args[0]; yield null; }
                case "commit" -> { commits.incrementAndGet(); yield null; }
                case "rollback" -> { rollbacks.incrementAndGet(); yield null; }
                case "close" -> { connectionClosed.set(true); yield null; }
                default -> null;
            });
        }

        private PreparedStatement preparedStatement(String query) {
            Map<Integer, Object> bound = new LinkedHashMap<>();
            parameters.add(bound);
            return proxy(PreparedStatement.class, (method, args) -> switch (method) {
                case "setString", "setLong", "setBoolean" -> { bound.put((Integer) args[0], args[1]); yield null; }
                case "setNull" -> {
                    bound.put((Integer) args[0], null);
                    nullTypes.add((Integer) args[1]);
                    yield null;
                }
                case "executeQuery" -> {
                    if (failQueries) throw new SQLException("planned query error");
                    yield resultSet(matchingRows(query, bound));
                }
                case "executeUpdate" -> {
                    if (failUpdates) throw new SQLException("planned update error");
                    yield applyUpdate(query, bound);
                }
                case "close" -> { statementClosed.set(true); yield null; }
                default -> null;
            });
        }

        private List<LinkedHashMap<String, Object>> matchingRows(String query, Map<Integer, Object> bound) {
            List<LinkedHashMap<String, Object>> matches = new ArrayList<>();
            Object value = bound.get(1);
            for (LinkedHashMap<String, Object> row : rows.values()) {
                boolean match = query.contains("WHERE user_id = ?")
                        ? ((Number) value).longValue() == ((Number) row.get("user_id")).longValue()
                        : query.contains("WHERE license_number = ?") && value.equals(row.get("license_number"));
                if (match) matches.add(new LinkedHashMap<>(row));
            }
            return matches;
        }

        private int applyUpdate(String query, Map<Integer, Object> bound) throws SQLException {
            if (query.startsWith("INSERT INTO veterinarian_profiles")) {
                long id = ((Number) bound.get(1)).longValue();
                rows.put(id, row(id, (String) bound.get(2), (String) bound.get(3),
                        (String) bound.get(4), (boolean) bound.get(5)));
                return 1;
            }
            if (query.startsWith("UPDATE veterinarian_profiles")) {
                long id = ((Number) bound.get(5)).longValue();
                LinkedHashMap<String, Object> existing = rows.get(id);
                if (existing == null) return 0;
                existing.put("license_number", bound.get(1));
                existing.put("specialty", bound.get(2));
                existing.put("clinic_address", bound.get(3));
                existing.put("available", bound.get(4));
                return 1;
            }
            throw new SQLException("Unexpected SQL in fixture");
        }

        private ResultSet resultSet(List<LinkedHashMap<String, Object>> found) {
            AtomicInteger cursor = new AtomicInteger(-1);
            AtomicBoolean lastWasNull = new AtomicBoolean();
            return proxy(ResultSet.class, (method, args) -> switch (method) {
                case "next" -> cursor.incrementAndGet() < found.size();
                case "getString", "getLong", "getBoolean" -> {
                    Object value = found.get(cursor.get()).get((String) args[0]);
                    lastWasNull.set(value == null);
                    if (method.equals("getLong")) yield value == null ? 0L : ((Number) value).longValue();
                    if (method.equals("getBoolean")) yield value != null && (boolean) value;
                    yield value;
                }
                case "wasNull" -> lastWasNull.get();
                case "close" -> { resultSetClosed.set(true); yield null; }
                default -> null;
            });
        }
    }

    @FunctionalInterface
    private interface Handler { Object call(String method, Object[] args) throws Throwable; }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Handler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> handler.call(method.getName(), args));
    }

}
