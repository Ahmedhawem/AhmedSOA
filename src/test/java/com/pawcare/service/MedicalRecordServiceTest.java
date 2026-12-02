package com.pawcare.service;

import com.pawcare.dao.JdbcExecutor;
import com.pawcare.dao.MedicalRecordDao;
import com.pawcare.exception.DataAccessException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.ValidationException;
import com.pawcare.model.MedicalRecord;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** JDBC proxy unit tests; these do not execute queries against MySQL. */
class MedicalRecordServiceTest {
    private static final LocalDateTime UPDATED_AT = LocalDateTime.of(2026, 5, 6, 7, 8, 9);

    @Test
    void findByIdReturnsMappedRecordAndRejectsMissingRecord() {
        Fixture db = new Fixture();
        db.rows.put(11L, row(11, 4, "Pollen", null, "A+"));
        MedicalRecordService service = service(db);

        assertEquals(record(11, 4, "Pollen", null, "A+"), service.findById(11));
        assertThrows(EntityNotFoundException.class, () -> service.findById(99));
        assertEquals(11L, db.parameters.get(0).get(1));
        assertEquals(99L, db.parameters.get(1).get(1));
        assertTrue(db.sql.get(0).contains("WHERE id = ?"));
    }

    @Test
    void findByAnimalIdReturnsDaoResultsAndBindsAnimalId() {
        Fixture db = new Fixture();
        db.rows.put(11L, row(11, 4, "Pollen", null, "A+"));
        db.rows.put(12L, row(12, 5, null, "None", null));

        List<MedicalRecord> found = service(db).findByAnimalId(4);

        assertEquals(List.of(record(11, 4, "Pollen", null, "A+")), found);
        assertEquals(4L, db.parameters.get(0).get(1));
        assertTrue(db.sql.get(0).contains("WHERE animal_id = ?"));
    }

    @Test
    void createReturnsGeneratedIdAndDatabaseManagedTimestamp() {
        Fixture db = new Fixture();
        MedicalRecord input = new MedicalRecord(null, 4L, "Pollen", null, "A+", null);

        MedicalRecord created = service(db).create(input);

        assertEquals(record(101, 4, "Pollen", null, "A+"), created);
        assertTrue(db.sql.get(0).startsWith("INSERT INTO medical_records"));
        assertEquals(4L, db.parameters.get(0).get(1));
        assertEquals("Pollen", db.parameters.get(0).get(2));
        assertNull(db.parameters.get(0).get(3));
        assertEquals("A+", db.parameters.get(0).get(4));
        assertEquals(1, db.commits.get());
        assertEquals(1, db.connectionsClosed.get());
        assertEquals(db.statementsCreated.get(), db.statementsClosed.get());
        assertEquals(db.resultSetsCreated.get(), db.resultSetsClosed.get());
    }

    @Test
    void updateChangesClinicalFieldsAndPreservesAnimalAndTimestamp() {
        Fixture db = new Fixture();
        db.rows.put(11L, row(11, 4, "Old", "Existing", "A+"));
        MedicalRecord update = record(11, 4, null, "Updated", null);

        MedicalRecord updated = service(db).update(update);

        assertEquals(record(11, 4, null, "Updated", null), updated);
        assertEquals(Types.LONGVARCHAR, db.nullTypes.get(1));
        assertNull(db.parameters.get(0).get(1));
        assertEquals("Updated", db.parameters.get(0).get(2));
        assertNull(db.parameters.get(0).get(3));
        assertEquals(11L, db.parameters.get(0).get(4));
        assertEquals(1, db.commits.get());
    }

    @Test
    void updateThrowsNotFoundWhenRecordDoesNotExist() {
        MedicalRecord update = record(77, 4, null, null, null);
        assertThrows(EntityNotFoundException.class, () -> service(new Fixture()).update(update));
    }

    @Test
    void validatesRequiredRecordsAndPositiveIdsBeforeJdbc() {
        Fixture db = new Fixture();
        MedicalRecordService service = service(db);

        assertThrows(ValidationException.class, () -> service.findById(0));
        assertThrows(ValidationException.class, () -> service.findByAnimalId(-2));
        assertThrows(ValidationException.class, () -> service.create(null));
        assertThrows(ValidationException.class,
                () -> service.create(new MedicalRecord(null, 0L, null, null, null, null)));
        assertThrows(ValidationException.class,
                () -> service.create(record(1, 4, null, null, null)));
        assertThrows(ValidationException.class,
                () -> service.update(new MedicalRecord(null, 4L, null, null, null, null)));
        assertThrows(ValidationException.class,
                () -> service.update(record(1, 0, null, null, null)));
        assertTrue(db.sql.isEmpty());
    }

    @Test
    void jdbcFailuresRemainDataAccessExceptionsAndResourcesAreClosed() {
        Fixture db = new Fixture();
        db.failQueries = true;

        assertThrows(DataAccessException.class, () -> service(db).findById(11));

        assertEquals(1, db.connectionsClosed.get());
        assertEquals(1, db.statementsClosed.get());
        assertEquals(0, db.resultSetsClosed.get());
    }

    private static MedicalRecordService service(Fixture db) {
        return new MedicalRecordService(new MedicalRecordDao(new JdbcExecutor(db::openConnection)));
    }

    private static MedicalRecord record(long id, long animalId, String allergies, String conditions, String bloodGroup) {
        return new MedicalRecord(id, animalId, allergies, conditions, bloodGroup, UPDATED_AT);
    }

    private static LinkedHashMap<String, Object> row(long id, long animalId, String allergies,
            String conditions, String bloodGroup) {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("animal_id", animalId);
        row.put("allergies", allergies);
        row.put("chronic_conditions", conditions);
        row.put("blood_group", bloodGroup);
        row.put("updated_at", Timestamp.valueOf(UPDATED_AT));
        return row;
    }

    private static final class Fixture {
        private final Map<Long, LinkedHashMap<String, Object>> rows = new LinkedHashMap<>();
        private final List<String> sql = new ArrayList<>();
        private final List<Map<Integer, Object>> parameters = new ArrayList<>();
        private final Map<Integer, Integer> nullTypes = new LinkedHashMap<>();
        private final AtomicInteger connectionsClosed = new AtomicInteger();
        private final AtomicInteger statementsCreated = new AtomicInteger();
        private final AtomicInteger statementsClosed = new AtomicInteger();
        private final AtomicInteger resultSetsCreated = new AtomicInteger();
        private final AtomicInteger resultSetsClosed = new AtomicInteger();
        private final AtomicInteger commits = new AtomicInteger();
        private long nextId = 101;
        private long generatedId;
        private boolean autoCommit = true;
        private boolean failQueries;

        private Connection openConnection() {
            return proxy(Connection.class, (proxy, method, args) -> switch (method.getName()) {
                case "prepareStatement" -> {
                    String query = (String) args[0];
                    sql.add(query);
                    statementsCreated.incrementAndGet();
                    yield statement(query);
                }
                case "createStatement" -> throw new AssertionError("PreparedStatement is required");
                case "getAutoCommit" -> autoCommit;
                case "setAutoCommit" -> { autoCommit = (boolean) args[0]; yield null; }
                case "commit" -> { commits.incrementAndGet(); yield null; }
                case "rollback", "close" -> { if (method.getName().equals("close")) connectionsClosed.incrementAndGet(); yield null; }
                default -> defaultValue(method.getReturnType());
            });
        }

        private PreparedStatement statement(String query) {
            Map<Integer, Object> bound = new LinkedHashMap<>();
            parameters.add(bound);
            return proxy(PreparedStatement.class, (proxy, method, args) -> switch (method.getName()) {
                case "setLong", "setString" -> { bound.put((Integer) args[0], args[1]); yield null; }
                case "setNull" -> {
                    bound.put((Integer) args[0], null);
                    nullTypes.put((Integer) args[0], (Integer) args[1]);
                    yield null;
                }
                case "executeQuery" -> {
                    if (failQueries) throw new SQLException("planned query failure");
                    yield resultSet(select(query, bound));
                }
                case "executeUpdate" -> update(query, bound);
                case "getGeneratedKeys" -> resultSet(List.of(generatedKey()));
                case "close" -> { statementsClosed.incrementAndGet(); yield null; }
                default -> defaultValue(method.getReturnType());
            });
        }

        private List<LinkedHashMap<String, Object>> select(String query, Map<Integer, Object> bound) {
            List<LinkedHashMap<String, Object>> selected = new ArrayList<>();
            if (query.contains("WHERE id = ?")) {
                LinkedHashMap<String, Object> found = rows.get(((Number) bound.get(1)).longValue());
                if (found != null) selected.add(new LinkedHashMap<>(found));
            } else if (query.contains("WHERE animal_id = ?")) {
                long animalId = ((Number) bound.get(1)).longValue();
                rows.values().stream().filter(row -> ((Number) row.get("animal_id")).longValue() == animalId)
                        .forEach(row -> selected.add(new LinkedHashMap<>(row)));
            }
            return selected;
        }

        private int update(String query, Map<Integer, Object> bound) {
            if (query.startsWith("INSERT INTO medical_records")) {
                generatedId = nextId++;
                LinkedHashMap<String, Object> inserted = row(generatedId, ((Number) bound.get(1)).longValue(),
                        (String) bound.get(2), (String) bound.get(3), (String) bound.get(4));
                rows.put(generatedId, inserted);
                return 1;
            }
            if (query.startsWith("UPDATE medical_records")) {
                LinkedHashMap<String, Object> existing = rows.get(((Number) bound.get(4)).longValue());
                if (existing == null) return 0;
                existing.put("allergies", bound.get(1));
                existing.put("chronic_conditions", bound.get(2));
                existing.put("blood_group", bound.get(3));
                return 1;
            }
            throw new AssertionError("Unexpected SQL update: " + query);
        }

        private LinkedHashMap<String, Object> generatedKey() {
            LinkedHashMap<String, Object> key = new LinkedHashMap<>();
            key.put("id", generatedId);
            return key;
        }

        private ResultSet resultSet(List<LinkedHashMap<String, Object>> selected) {
            resultSetsCreated.incrementAndGet();
            AtomicInteger index = new AtomicInteger(-1);
            AtomicBoolean lastWasNull = new AtomicBoolean();
            return proxy(ResultSet.class, (proxy, method, args) -> switch (method.getName()) {
                case "next" -> index.incrementAndGet() < selected.size();
                case "getLong", "getString", "getTimestamp" -> {
                    LinkedHashMap<String, Object> current = selected.get(index.get());
                    Object value = args[0] instanceof Integer column
                            ? new ArrayList<>(current.values()).get(column - 1)
                            : current.get((String) args[0]);
                    lastWasNull.set(value == null);
                    if (method.getName().equals("getLong")) yield value == null ? 0L : ((Number) value).longValue();
                    yield value;
                }
                case "wasNull" -> lastWasNull.get();
                case "close" -> { resultSetsClosed.incrementAndGet(); yield null; }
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
