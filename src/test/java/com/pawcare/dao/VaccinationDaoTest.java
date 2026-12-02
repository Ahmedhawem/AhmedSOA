package com.pawcare.dao;

import com.pawcare.exception.DataAccessException;
import com.pawcare.model.Vaccination;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** JDBC proxy unit tests: these verify DAO behavior, not execution against MySQL. */
class VaccinationDaoTest {
    private static final LocalDate ADMINISTERED = LocalDate.of(2026, 4, 3);
    private static final LocalDate NEXT_DUE = LocalDate.of(2027, 4, 3);

    @Test
    void findByIdMapsAllColumnsAndBindsId() {
        FakeDb db = new FakeDb();
        db.medicalRecordToAnimal.put(70L, 12L);
        db.rows.put(31L, row(31, 70, 80, "RABIES", "Rabies vaccine", Date.valueOf(ADMINISTERED),
                Date.valueOf(NEXT_DUE), "LOT-123"));

        Vaccination found = dao(db).findById(31).orElseThrow();

        assertEquals(new Vaccination(31L, 70L, 80L, "RABIES", "Rabies vaccine", ADMINISTERED,
                NEXT_DUE, "LOT-123"), found);
        assertEquals(31L, db.parameters.get(0).get(1));
        assertTrue(db.sql.get(0).contains("WHERE id = ?"));
        assertTrue(db.allPrepared);
    }

    @Test
    void nullableNextDueDateAndBatchNumberMapAndBindAsNull() {
        FakeDb db = new FakeDb();
        db.medicalRecordToAnimal.put(70L, 12L);
        db.rows.put(31L, row(31, 70, 80, "RABIES", "Rabies vaccine", Date.valueOf(ADMINISTERED), null, null));
        VaccinationDao dao = dao(db);

        Vaccination found = dao.findById(31).orElseThrow();
        dao.create(new Vaccination(null, 70L, 80L, "RABIES", "Rabies vaccine", ADMINISTERED, null, null));

        assertNull(found.nextDueDate());
        assertNull(found.batchNumber());
        assertNull(db.parameters.get(1).get(6));
        assertNull(db.parameters.get(1).get(7));
    }

    @Test
    void findByIdReturnsEmptyWhenMissing() {
        assertTrue(dao(new FakeDb()).findById(900).isEmpty());
    }

    @Test
    void findByAnimalIdJoinsMedicalRecordAndBindsAnimalId() {
        FakeDb db = new FakeDb();
        db.medicalRecordToAnimal.put(70L, 12L);
        db.medicalRecordToAnimal.put(71L, 13L);
        db.rows.put(31L, row(31, 70, 80, "RABIES", "Rabies vaccine", Date.valueOf(ADMINISTERED), null, null));
        db.rows.put(32L, row(32, 71, 80, "DISTEMPER", "Distemper vaccine", Date.valueOf(ADMINISTERED), null, null));

        List<Vaccination> found = dao(db).findByAnimalId(12);

        assertEquals(1, found.size());
        assertEquals(70L, found.get(0).medicalRecordId());
        assertEquals(12L, db.parameters.get(0).get(1));
        assertTrue(db.sql.get(0).contains("JOIN medical_records mr"));
        assertTrue(db.sql.get(0).contains("WHERE mr.animal_id = ?"));
    }

    @Test
    void createReturnsGeneratedIdAndPersistedFields() {
        FakeDb db = new FakeDb();
        db.medicalRecordToAnimal.put(70L, 12L);
        Vaccination input = new Vaccination(null, 70L, 80L, "RABIES", "Rabies vaccine",
                ADMINISTERED, NEXT_DUE, "LOT-123");

        Vaccination created = dao(db).create(input);

        assertEquals(101L, created.id());
        assertEquals(70L, created.medicalRecordId());
        assertEquals(80L, created.veterinarianId());
        assertEquals("RABIES", created.vaccineCode());
        assertEquals("Rabies vaccine", created.vaccineName());
        assertEquals(ADMINISTERED, created.administeredDate());
        assertEquals(NEXT_DUE, created.nextDueDate());
        assertEquals("LOT-123", created.batchNumber());
        assertEquals(70L, db.parameters.get(0).get(1));
        assertEquals(80L, db.parameters.get(0).get(2));
        assertEquals(Date.valueOf(ADMINISTERED), db.parameters.get(0).get(5));
        assertEquals(Date.valueOf(NEXT_DUE), db.parameters.get(0).get(6));
        assertTrue(db.sql.get(0).startsWith("INSERT INTO vaccinations"));
        assertEquals(1, db.commits);
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementsClosed.get());
        assertTrue(db.resultSetsClosed.get());
    }

    @Test
    void jdbcErrorsAreWrappedWithoutExposingMedicalDetailsAndCloseResources() {
        FakeDb db = new FakeDb();
        db.failQueries = true;

        DataAccessException error = assertThrows(DataAccessException.class, () -> dao(db).findById(31));

        assertEquals("Échec d'une requête JDBC.", error.getMessage());
        assertInstanceOf(SQLException.class, error.getCause());
        assertFalse(error.getMessage().contains("Rabies"));
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementsClosed.get());
        assertTrue(db.resultSetsClosed.get());
    }

    @Test
    void createRejectsAlreadyPersistedInput() {
        FakeDb db = new FakeDb();
        assertThrows(IllegalArgumentException.class, () -> dao(db).create(new Vaccination(1L, 70L, 80L,
                "RABIES", "Rabies vaccine", ADMINISTERED, null, null)));
        assertTrue(db.sql.isEmpty());
    }

    private static VaccinationDao dao(FakeDb db) {
        return new VaccinationDao(new JdbcExecutor(db::connection));
    }

    private static LinkedHashMap<String, Object> row(long id, long medicalRecordId, long veterinarianId,
            String vaccineCode, String vaccineName, Date administered, Date nextDue, String batchNumber) {
        LinkedHashMap<String, Object> values = new LinkedHashMap<>();
        values.put("id", id);
        values.put("medical_record_id", medicalRecordId);
        values.put("veterinarian_id", veterinarianId);
        values.put("vaccine_code", vaccineCode);
        values.put("vaccine_name", vaccineName);
        values.put("administered_date", administered);
        values.put("next_due_date", nextDue);
        values.put("batch_number", batchNumber);
        return values;
    }

    private static final class FakeDb {
        private final Map<Long, LinkedHashMap<String, Object>> rows = new LinkedHashMap<>();
        private final Map<Long, Long> medicalRecordToAnimal = new LinkedHashMap<>();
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
                case "setLong", "setString", "setDate", "setNull" -> {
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
            if (!query.startsWith("INSERT INTO vaccinations")) {
                throw new AssertionError("Unexpected update SQL: " + query);
            }
            long id = nextId++;
            rows.put(id, row(id, ((Number) p.get(1)).longValue(), ((Number) p.get(2)).longValue(),
                    (String) p.get(3), (String) p.get(4), (Date) p.get(5), (Date) p.get(6), (String) p.get(7)));
            return 1;
        }

        private List<Map<String, Object>> select(String query, Map<Integer, Object> p) {
            if (query.contains("FROM vaccinations WHERE id = ?")) {
                Map<String, Object> match = rows.get(((Number) p.get(1)).longValue());
                return match == null ? List.of() : List.of(match);
            }
            if (query.contains("JOIN medical_records")) {
                long animalId = ((Number) p.get(1)).longValue();
                return rows.values().stream()
                        .filter(value -> medicalRecordToAnimal.get((Long) value.get("medical_record_id")) != null
                                && medicalRecordToAnimal.get((Long) value.get("medical_record_id")) == animalId)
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
                case "getString", "getDate" -> {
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
