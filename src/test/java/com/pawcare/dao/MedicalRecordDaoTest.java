package com.pawcare.dao;

import com.pawcare.exception.DataAccessException;
import com.pawcare.model.MedicalRecord;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** JDBC proxy unit tests: these verify DAO behavior, not execution against MySQL. */
class MedicalRecordDaoTest {
    private static final java.time.LocalDateTime UPDATED =
            java.time.LocalDateTime.of(2026, 3, 4, 5, 6, 7);

    @Test
    void findByIdMapsAllFieldsAndBindsId() {
        FakeDb db = new FakeDb();
        db.rows.put(21L, row(21, 6, "Pollen", "None known", "A+", Timestamp.valueOf(UPDATED)));

        MedicalRecord found = dao(db).findById(21).orElseThrow();

        assertEquals(new MedicalRecord(21L, 6L, "Pollen", "None known", "A+", UPDATED), found);
        assertEquals(21L, db.parameters.get(0).get(1));
        assertTrue(db.sql.get(0).contains("WHERE id = ?"));
        assertTrue(db.allPrepared);
    }

    @Test
    void nullableClinicalFieldsMapAsNull() {
        FakeDb db = new FakeDb();
        db.rows.put(22L, row(22, 6, null, null, null, Timestamp.valueOf(UPDATED)));

        MedicalRecord found = dao(db).findById(22).orElseThrow();

        assertNull(found.allergies());
        assertNull(found.chronicConditions());
        assertNull(found.bloodGroup());
    }

    @Test
    void findByIdReturnsEmptyWhenMissing() {
        assertTrue(dao(new FakeDb()).findById(500).isEmpty());
    }

    @Test
    void findByAnimalIdReturnsMatchingRecordAndBindsAnimalId() {
        FakeDb db = new FakeDb();
        db.rows.put(1L, row(1, 42, "Dust", null, null, Timestamp.valueOf(UPDATED)));
        db.rows.put(2L, row(2, 43, null, "Arthritis", null, Timestamp.valueOf(UPDATED)));

        List<MedicalRecord> found = dao(db).findByAnimalId(42);

        assertEquals(1, found.size());
        assertEquals(42L, found.get(0).animalId());
        assertEquals("Dust", found.get(0).allergies());
        assertEquals(42L, db.parameters.get(0).get(1));
        assertTrue(db.sql.get(0).contains("WHERE animal_id = ?"));
    }

    @Test
    void createReturnsGeneratedIdAndDatabaseTimestamp() {
        FakeDb db = new FakeDb();
        MedicalRecord input = new MedicalRecord(null, 6L, "Pollen", null, "A+", null);

        MedicalRecord created = dao(db).create(input);

        assertEquals(101L, created.id());
        assertEquals(6L, created.animalId());
        assertEquals("Pollen", created.allergies());
        assertNull(created.chronicConditions());
        assertEquals("A+", created.bloodGroup());
        assertEquals(UPDATED, created.updatedAt());
        assertEquals(6L, db.parameters.get(0).get(1));
        assertNull(db.parameters.get(0).get(3));
        assertTrue(db.sql.get(0).startsWith("INSERT INTO medical_records"));
        assertEquals(1, db.commits);
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementsClosed.get());
        assertTrue(db.resultSetsClosed.get());
    }

    @Test
    void updateChangesOnlyClinicalFieldsAndPreservesAnimalAndTimestamp() {
        FakeDb db = new FakeDb();
        db.rows.put(21L, row(21, 6, "Old allergy", null, "A+", Timestamp.valueOf(UPDATED)));
        MedicalRecord changes = new MedicalRecord(21L, 999L, "New allergy", "Asthma", "B-", UPDATED.plusDays(1));

        MedicalRecord updated = dao(db).update(changes).orElseThrow();

        assertEquals(21L, updated.id());
        assertEquals(6L, updated.animalId());
        assertEquals("New allergy", updated.allergies());
        assertEquals("Asthma", updated.chronicConditions());
        assertEquals("B-", updated.bloodGroup());
        assertEquals(UPDATED, updated.updatedAt());
        assertFalse(db.sql.get(0).contains("animal_id ="));
        assertFalse(db.sql.get(0).contains("updated_at ="));
        assertEquals(21L, db.parameters.get(0).get(4));
        assertTrue(dao(db).update(new MedicalRecord(999L, 6L, null, null, null, UPDATED)).isEmpty());
        assertThrows(IllegalArgumentException.class,
                () -> dao(db).update(new MedicalRecord(null, 6L, null, null, null, null)));
    }

    @Test
    void jdbcErrorsAreWrappedAndResourcesAreClosed() {
        FakeDb db = new FakeDb();
        db.failQueries = true;

        DataAccessException error = assertThrows(DataAccessException.class, () -> dao(db).findById(21));

        assertEquals("Échec d'une requête JDBC.", error.getMessage());
        assertInstanceOf(SQLException.class, error.getCause());
        assertFalse(error.getMessage().contains("Pollen"));
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementsClosed.get());
        assertTrue(db.resultSetsClosed.get());
    }

    @Test
    void createRejectsAlreadyPersistedInput() {
        FakeDb db = new FakeDb();
        assertThrows(IllegalArgumentException.class, () -> dao(db).create(
                new MedicalRecord(1L, 6L, null, null, null, UPDATED)));
        assertTrue(db.sql.isEmpty());
    }

    private static MedicalRecordDao dao(FakeDb db) {
        return new MedicalRecordDao(new JdbcExecutor(db::connection));
    }

    private static LinkedHashMap<String, Object> row(long id, long animalId, String allergies,
            String chronicConditions, String bloodGroup, Timestamp updatedAt) {
        LinkedHashMap<String, Object> values = new LinkedHashMap<>();
        values.put("id", id);
        values.put("animal_id", animalId);
        values.put("allergies", allergies);
        values.put("chronic_conditions", chronicConditions);
        values.put("blood_group", bloodGroup);
        values.put("updated_at", updatedAt);
        return values;
    }

    private static final class FakeDb {
        private final Map<Long, LinkedHashMap<String, Object>> rows = new LinkedHashMap<>();
        private final List<String> sql = new ArrayList<>();
        private final List<Map<Integer, Object>> parameters = new ArrayList<>();
        private final AtomicBoolean connectionClosed = new AtomicBoolean();
        private final AtomicBoolean statementsClosed = new AtomicBoolean(true);
        private final AtomicBoolean resultSetsClosed = new AtomicBoolean(true);
        private long nextId = 101;
        private boolean autoCommit = true;
        private boolean failQueries;
        private boolean allPrepared = true;
        private int commits;

        private Connection connection() {
            connectionClosed.set(false);
            return proxy(Connection.class, (method, args) -> switch (method) {
                case "prepareStatement" -> {
                    String query = (String) args[0];
                    sql.add(query);
                    statementsClosed.set(false);
                    yield preparedStatement(query);
                }
                case "createStatement" -> { allPrepared = false; throw new AssertionError("Expected PreparedStatement"); }
                case "getAutoCommit" -> autoCommit;
                case "setAutoCommit" -> { autoCommit = (boolean) args[0]; yield null; }
                case "commit" -> { commits++; yield null; }
                case "rollback" -> null;
                case "close" -> { connectionClosed.set(true); yield null; }
                case "isClosed" -> connectionClosed.get();
                default -> null;
            });
        }

        private PreparedStatement preparedStatement(String query) {
            Map<Integer, Object> bound = new LinkedHashMap<>();
            parameters.add(bound);
            return proxy(PreparedStatement.class, (method, args) -> switch (method) {
                case "setLong", "setString", "setNull" -> {
                    bound.put((Integer) args[0], method.equals("setNull") ? null : args[1]); yield null;
                }
                case "executeQuery" -> {
                    if (failQueries) throw new SQLException("planned JDBC failure");
                    yield resultSet(select(query, bound));
                }
                case "executeUpdate" -> execute(query, bound);
                case "getGeneratedKeys" -> resultSet(List.of(Map.of("generated", nextId - 1)));
                case "close" -> { statementsClosed.set(true); yield null; }
                default -> null;
            });
        }

        private int execute(String query, Map<Integer, Object> p) {
            if (query.startsWith("INSERT")) {
                long id = nextId++;
                rows.put(id, row(id, ((Number) p.get(1)).longValue(), (String) p.get(2),
                        (String) p.get(3), (String) p.get(4), Timestamp.valueOf(UPDATED)));
                return 1;
            }
            if (query.startsWith("UPDATE")) {
                long id = ((Number) p.get(4)).longValue();
                LinkedHashMap<String, Object> existing = rows.get(id);
                if (existing == null) return 0;
                existing.put("allergies", p.get(1));
                existing.put("chronic_conditions", p.get(2));
                existing.put("blood_group", p.get(3));
                return 1;
            }
            throw new AssertionError("Unexpected update SQL: " + query);
        }

        private List<Map<String, Object>> select(String query, Map<Integer, Object> p) {
            if (query.contains("WHERE id = ?")) {
                Map<String, Object> match = rows.get(((Number) p.get(1)).longValue());
                return match == null ? List.of() : List.of(match);
            }
            if (query.contains("WHERE animal_id = ?")) {
                long animalId = ((Number) p.get(1)).longValue();
                return rows.values().stream()
                        .filter(value -> ((Number) value.get("animal_id")).longValue() == animalId)
                        .map(value -> (Map<String, Object>) value).toList();
            }
            throw new AssertionError("Unexpected query SQL: " + query);
        }

        private ResultSet resultSet(List<? extends Map<String, Object>> values) {
            resultSetsClosed.set(false);
            int[] index = {-1};
            boolean[] wasNull = {false};
            return proxy(ResultSet.class, (method, args) -> switch (method) {
                case "next" -> ++index[0] < values.size();
                case "getLong" -> {
                    Object value = value(values.get(index[0]), args[0]);
                    wasNull[0] = value == null;
                    yield value == null ? 0L : ((Number) value).longValue();
                }
                case "getString", "getTimestamp" -> {
                    Object value = value(values.get(index[0]), args[0]);
                    wasNull[0] = value == null;
                    yield value;
                }
                case "wasNull" -> wasNull[0];
                case "close" -> { resultSetsClosed.set(true); yield null; }
                default -> null;
            });
        }

        private Object value(Map<String, Object> row, Object column) {
            if (column instanceof Integer position) {
                return row.values().stream().skip(position - 1L).findFirst().orElse(null);
            }
            return row.get(column);
        }
    }

    private interface Handler { Object call(String method, Object[] args) throws Throwable; }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Handler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> handler.call(method.getName(), args));
    }
}
