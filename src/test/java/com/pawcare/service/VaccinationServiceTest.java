package com.pawcare.service;

import com.pawcare.dao.JdbcExecutor;
import com.pawcare.dao.VaccinationDao;
import com.pawcare.exception.DataAccessException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.ValidationException;
import com.pawcare.model.Vaccination;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** JDBC proxy tests; these do not execute queries against MySQL. */
class VaccinationServiceTest {
    private static final java.time.LocalDate ADMINISTERED = java.time.LocalDate.of(2026, 4, 10);
    private static final java.time.LocalDate DUE = java.time.LocalDate.of(2027, 4, 10);

    @Test
    void findByIdReturnsMappedVaccinationAndThrowsWhenMissing() {
        Fixture db = new Fixture();
        db.rows.put(11L, row(11, 4, 8, "RABIES", "Rabies", ADMINISTERED, DUE, "B-1"));
        VaccinationService service = service(db);

        assertEquals(vaccination(11, 4, 8, "RABIES", "Rabies", ADMINISTERED, DUE, "B-1"),
                service.findById(11));
        assertThrows(EntityNotFoundException.class, () -> service.findById(99));
        assertEquals(11L, db.parameters.get(0).get(1));
        assertEquals(99L, db.parameters.get(1).get(1));
    }

    @Test
    void findByAnimalIdReturnsDaoResultsAndBindsAnimalId() {
        Fixture db = new Fixture();
        db.rows.put(11L, row(11, 4, 8, "RABIES", "Rabies", ADMINISTERED, DUE, null));
        db.rows.put(12L, row(12, 5, 8, "FLU", "Influenza", ADMINISTERED, null, "B-2"));
        db.animalIdsByMedicalRecord.put(4L, 4L);
        db.animalIdsByMedicalRecord.put(5L, 5L);

        assertEquals(List.of(vaccination(11, 4, 8, "RABIES", "Rabies", ADMINISTERED, DUE, null)),
                service(db).findByAnimalId(4));
        assertEquals(4L, db.parameters.get(0).get(1));
        assertTrue(db.sql.get(0).contains("WHERE mr.animal_id = ?"));
    }

    @Test
    void createReturnsGeneratedIdAndBindsNullableValues() {
        Fixture db = new Fixture();
        Vaccination input = vaccination(null, 4, 8, "RABIES", "Rabies", ADMINISTERED, null, null);

        Vaccination created = service(db).create(input);

        assertEquals(vaccination(101, 4, 8, "RABIES", "Rabies", ADMINISTERED, null, null), created);
        assertTrue(db.sql.get(0).startsWith("INSERT INTO vaccinations"));
        assertEquals(4L, db.parameters.get(0).get(1));
        assertEquals(8L, db.parameters.get(0).get(2));
        assertEquals("RABIES", db.parameters.get(0).get(3));
        assertEquals(Date.valueOf(ADMINISTERED), db.parameters.get(0).get(5));
        assertNull(db.parameters.get(0).get(6));
        assertNull(db.parameters.get(0).get(7));
        assertEquals(1, db.commits);
        assertEquals(db.statementsCreated, db.statementsClosed);
        assertEquals(db.resultSetsCreated, db.resultSetsClosed);
    }

    @Test
    void validatesIdsEssentialFieldsAndNewRecordIdentityBeforeJdbc() {
        Fixture db = new Fixture();
        VaccinationService service = service(db);

        assertThrows(ValidationException.class, () -> service.findById(0));
        assertThrows(ValidationException.class, () -> service.findByAnimalId(-1));
        assertThrows(ValidationException.class, () -> service.create(null));
        assertThrows(ValidationException.class,
                () -> service.create(vaccination(null, 0, 8, "RABIES", "Rabies", ADMINISTERED, null, null)));
        assertThrows(ValidationException.class,
                () -> service.create(vaccination(null, 4, 0, "RABIES", "Rabies", ADMINISTERED, null, null)));
        assertThrows(ValidationException.class,
                () -> service.create(vaccination(null, 4, 8, "  ", "Rabies", ADMINISTERED, null, null)));
        assertThrows(ValidationException.class,
                () -> service.create(vaccination(1, 4, 8, "RABIES", "Rabies", ADMINISTERED, null, null)));
        assertTrue(db.sql.isEmpty());
    }

    @Test
    void jdbcFailuresPropagateAsDataAccessException() {
        Fixture db = new Fixture();
        db.failQueries = true;
        assertThrows(DataAccessException.class, () -> service(db).findById(11));
    }

    private static VaccinationService service(Fixture db) {
        return new VaccinationService(new VaccinationDao(new JdbcExecutor(db::openConnection)));
    }

    private static Vaccination vaccination(Integer id, long medicalRecordId, long veterinarianId,
            String code, String name, java.time.LocalDate administered, java.time.LocalDate due, String batch) {
        return new Vaccination(id == null ? null : id.longValue(), medicalRecordId, veterinarianId,
                code, name, administered, due, batch);
    }

    private static LinkedHashMap<String, Object> row(long id, long medicalRecordId, long vetId,
            String code, String name, java.time.LocalDate administered, java.time.LocalDate due, String batch) {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("medical_record_id", medicalRecordId);
        row.put("veterinarian_id", vetId);
        row.put("vaccine_code", code);
        row.put("vaccine_name", name);
        row.put("administered_date", Date.valueOf(administered));
        row.put("next_due_date", due == null ? null : Date.valueOf(due));
        row.put("batch_number", batch);
        return row;
    }

    private static final class Fixture {
        private final Map<Long, LinkedHashMap<String, Object>> rows = new LinkedHashMap<>();
        private final Map<Long, Long> animalIdsByMedicalRecord = new LinkedHashMap<>();
        private final List<String> sql = new ArrayList<>();
        private final List<Map<Integer, Object>> parameters = new ArrayList<>();
        private int statementsCreated;
        private int statementsClosed;
        private int resultSetsCreated;
        private int resultSetsClosed;
        private int commits;
        private long generatedId;
        private boolean autoCommit = true;
        private boolean failQueries;

        private Connection openConnection() {
            return proxy(Connection.class, (proxy, method, args) -> switch (method.getName()) {
                case "prepareStatement" -> {
                    String query = (String) args[0];
                    sql.add(query);
                    statementsCreated++;
                    yield statement(query);
                }
                case "createStatement" -> throw new AssertionError("PreparedStatement is required");
                case "getAutoCommit" -> autoCommit;
                case "setAutoCommit" -> { autoCommit = (boolean) args[0]; yield null; }
                case "commit" -> { commits++; yield null; }
                case "rollback", "close" -> null;
                default -> defaultValue(method.getReturnType());
            });
        }

        private PreparedStatement statement(String query) {
            Map<Integer, Object> bound = new LinkedHashMap<>();
            parameters.add(bound);
            return proxy(PreparedStatement.class, (proxy, method, args) -> switch (method.getName()) {
                case "setLong", "setString", "setDate" -> { bound.put((Integer) args[0], args[1]); yield null; }
                case "setNull" -> { bound.put((Integer) args[0], null); yield null; }
                case "executeQuery" -> {
                    if (failQueries) throw new SQLException("planned query failure");
                    yield resultSet(select(query, bound));
                }
                case "executeUpdate" -> insert(query, bound);
                case "getGeneratedKeys" -> resultSet(List.of(Map.of("id", generatedId)));
                case "close" -> { statementsClosed++; yield null; }
                default -> defaultValue(method.getReturnType());
            });
        }

        private List<LinkedHashMap<String, Object>> select(String query, Map<Integer, Object> bound) {
            List<LinkedHashMap<String, Object>> selected = new ArrayList<>();
            if (query.contains("WHERE id = ?")) {
                LinkedHashMap<String, Object> found = rows.get(((Number) bound.get(1)).longValue());
                if (found != null) selected.add(new LinkedHashMap<>(found));
            } else if (query.contains("WHERE mr.animal_id = ?")) {
                long animalId = ((Number) bound.get(1)).longValue();
                rows.values().stream().filter(row -> animalId == animalIdsByMedicalRecord.getOrDefault(
                                ((Number) row.get("medical_record_id")).longValue(), -1L))
                        .forEach(row -> selected.add(new LinkedHashMap<>(row)));
            }
            return selected;
        }

        private int insert(String query, Map<Integer, Object> bound) {
            if (!query.startsWith("INSERT INTO vaccinations")) throw new AssertionError("Unexpected SQL: " + query);
            generatedId = 101;
            rows.put(generatedId, row(generatedId, ((Number) bound.get(1)).longValue(),
                    ((Number) bound.get(2)).longValue(), (String) bound.get(3), (String) bound.get(4),
                    ((Date) bound.get(5)).toLocalDate(), bound.get(6) == null ? null : ((Date) bound.get(6)).toLocalDate(),
                    (String) bound.get(7)));
            return 1;
        }

        private ResultSet resultSet(List<? extends Map<String, Object>> selected) {
            resultSetsCreated++;
            AtomicInteger cursor = new AtomicInteger(-1);
            return proxy(ResultSet.class, (proxy, method, args) -> switch (method.getName()) {
                case "next" -> cursor.incrementAndGet() < selected.size();
                case "getLong", "getString", "getDate" -> {
                    Map<String, Object> current = selected.get(cursor.get());
                    Object value = args[0] instanceof Integer column
                            ? new ArrayList<>(current.values()).get(column - 1) : current.get((String) args[0]);
                    if (method.getName().equals("getLong")) yield value == null ? 0L : ((Number) value).longValue();
                    yield value;
                }
                case "wasNull" -> false;
                case "close" -> { resultSetsClosed++; yield null; }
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
