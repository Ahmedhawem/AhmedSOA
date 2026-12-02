package com.pawcare.dao;

import com.pawcare.exception.DataAccessException;
import com.pawcare.model.Treatment;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** JDBC proxy unit tests: these verify DAO behavior, not execution against MySQL. */
class TreatmentDaoTest {
    private static final LocalDateTime TREATMENT_DATE = LocalDateTime.of(2026, 2, 3, 4, 5, 6);
    private static final LocalDateTime DATABASE_DEFAULT_DATE = LocalDateTime.of(2026, 3, 4, 5, 6, 7);

    @Test
    void findByIdMapsEveryColumnAndBindsId() {
        FakeDb db = new FakeDb();
        db.rows.put(41L, row(41, 20, 30, 50L, TREATMENT_DATE,
                "Otitis", "Medication", "5 ml daily", "Follow-up needed"));

        Treatment found = dao(db).findById(41).orElseThrow();

        assertEquals(new Treatment(41L, 20L, 30L, 50L, TREATMENT_DATE,
                "Otitis", "Medication", "5 ml daily", "Follow-up needed"), found);
        assertEquals(41L, db.parameters.get(0).get(1));
        assertTrue(db.sql.get(0).contains("WHERE id = ?"));
        assertTrue(db.allPrepared);
    }

    @Test
    void nullableAppointmentDosageAndNotesMapCorrectly() {
        FakeDb db = new FakeDb();
        db.rows.put(41L, row(41, 20, 30, null, TREATMENT_DATE, "Diagnosis", "Medicine", null, null));

        Treatment found = dao(db).findById(41).orElseThrow();

        assertNull(found.appointmentId());
        assertNull(found.dosage());
        assertNull(found.clinicalNotes());
    }

    @Test
    void findByIdReturnsEmptyWhenMissing() {
        assertTrue(dao(new FakeDb()).findById(800).isEmpty());
    }

    @Test
    void findByMedicalRecordIdFiltersHistoryAndBindsForeignKey() {
        FakeDb db = new FakeDb();
        db.rows.put(41L, row(41, 20, 30, null, TREATMENT_DATE, "A", "M1", null, null));
        db.rows.put(42L, row(42, 21, 30, null, TREATMENT_DATE.plusDays(1), "B", "M2", null, null));

        List<Treatment> found = dao(db).findByMedicalRecordId(20);

        assertEquals(1, found.size());
        assertEquals(20L, found.get(0).medicalRecordId());
        assertEquals(20L, db.parameters.get(0).get(1));
        assertTrue(db.sql.get(0).contains("WHERE medical_record_id = ?"));
    }

    @Test
    void createReturnsGeneratedIdAndPersistsProvidedDateAndNullableValues() {
        FakeDb db = new FakeDb();
        Treatment input = new Treatment(null, 20L, 30L, 50L, TREATMENT_DATE,
                "Otitis", "Medication", null, "Check again");

        Treatment created = dao(db).create(input);

        assertEquals(101L, created.id());
        assertEquals(20L, created.medicalRecordId());
        assertEquals(30L, created.veterinarianId());
        assertEquals(50L, created.appointmentId());
        assertEquals(TREATMENT_DATE, created.treatmentDate());
        assertEquals("Otitis", created.diagnosis());
        assertEquals("Medication", created.medication());
        assertNull(created.dosage());
        assertEquals("Check again", created.clinicalNotes());
        assertEquals(20L, db.parameters.get(0).get(1));
        assertEquals(30L, db.parameters.get(0).get(2));
        assertEquals(50L, db.parameters.get(0).get(3));
        assertEquals(Timestamp.valueOf(TREATMENT_DATE), db.parameters.get(0).get(4));
        assertNull(db.parameters.get(0).get(7));
        assertTrue(db.sql.get(0).startsWith("INSERT INTO treatments"));
        assertEquals(1, db.commits);
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementsClosed.get());
        assertTrue(db.resultSetsClosed.get());
    }

    @Test
    void createUsesDatabaseDefaultWhenTreatmentDateIsAbsent() {
        FakeDb db = new FakeDb();

        Treatment created = dao(db).create(new Treatment(null, 20L, 30L, null, null,
                "Diagnosis", "Medicine", "Once", null));

        assertEquals(DATABASE_DEFAULT_DATE, created.treatmentDate());
        assertTrue(db.sql.get(0).contains("diagnosis, medication, dosage, clinical_notes"));
        assertNull(db.parameters.get(0).get(3));
        assertTrue(db.resultSetsClosed.get());
    }

    @Test
    void jdbcErrorsAreWrappedWithoutExposingClinicalDetailsAndResourcesAreClosed() {
        FakeDb db = new FakeDb();
        db.failQueries = true;

        DataAccessException error = assertThrows(DataAccessException.class, () -> dao(db).findById(41));

        assertEquals("Échec d'une requête JDBC.", error.getMessage());
        assertInstanceOf(SQLException.class, error.getCause());
        assertFalse(error.getMessage().contains("Otitis"));
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementsClosed.get());
        assertTrue(db.resultSetsClosed.get());
    }

    @Test
    void createRejectsAlreadyPersistedInput() {
        FakeDb db = new FakeDb();
        assertThrows(IllegalArgumentException.class, () -> dao(db).create(new Treatment(1L, 20L, 30L,
                null, TREATMENT_DATE, "Diagnosis", "Medicine", null, null)));
        assertTrue(db.sql.isEmpty());
    }

    private static TreatmentDao dao(FakeDb db) {
        return new TreatmentDao(new JdbcExecutor(db::connection));
    }

    private static LinkedHashMap<String, Object> row(long id, long medicalRecordId, long veterinarianId,
            Long appointmentId, LocalDateTime treatmentDate, String diagnosis, String medication,
            String dosage, String clinicalNotes) {
        LinkedHashMap<String, Object> values = new LinkedHashMap<>();
        values.put("id", id);
        values.put("medical_record_id", medicalRecordId);
        values.put("veterinarian_id", veterinarianId);
        values.put("appointment_id", appointmentId);
        values.put("treatment_date", Timestamp.valueOf(treatmentDate));
        values.put("diagnosis", diagnosis);
        values.put("medication", medication);
        values.put("dosage", dosage);
        values.put("clinical_notes", clinicalNotes);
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
                case "setLong", "setString", "setTimestamp", "setNull" -> {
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
            if (!query.startsWith("INSERT INTO treatments")) {
                throw new AssertionError("Unexpected update SQL: " + query);
            }
            boolean withDate = query.contains("treatment_date,");
            long id = nextId++;
            int offset = withDate ? 1 : 0;
            LocalDateTime treatmentDate = withDate ? ((Timestamp) p.get(4)).toLocalDateTime()
                    : DATABASE_DEFAULT_DATE;
            rows.put(id, row(id, ((Number) p.get(1)).longValue(), ((Number) p.get(2)).longValue(),
                    (Long) p.get(3), treatmentDate, (String) p.get(4 + offset), (String) p.get(5 + offset),
                    (String) p.get(6 + offset), (String) p.get(7 + offset)));
            return 1;
        }

        private List<Map<String, Object>> select(String query, Map<Integer, Object> p) {
            if (query.contains("FROM treatments WHERE id = ?")) {
                Map<String, Object> match = rows.get(((Number) p.get(1)).longValue());
                return match == null ? List.of() : List.of(match);
            }
            if (query.contains("WHERE medical_record_id = ?")) {
                long wanted = ((Number) p.get(1)).longValue();
                return rows.values().stream()
                        .filter(value -> ((Number) value.get("medical_record_id")).longValue() == wanted)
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
