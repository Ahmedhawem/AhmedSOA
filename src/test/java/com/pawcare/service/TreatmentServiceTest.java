package com.pawcare.service;

import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ConflictException;
import com.pawcare.exception.DataAccessException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.TransactionException;
import com.pawcare.exception.ValidationException;
import com.pawcare.model.Appointment;
import com.pawcare.model.AppointmentStatus;
import com.pawcare.model.Treatment;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** JDBC proxy tests; these do not execute queries against MySQL. */
class TreatmentServiceTest {
    private static final java.time.LocalDateTime TREATMENT_DATE =
            java.time.LocalDateTime.of(2026, 7, 8, 9, 10, 11);

    @Test
    void findByIdReturnsMappedTreatmentAndThrowsWhenMissing() {
        Fixture db = new Fixture();
        db.treatmentRows.put(11L, row(11, 4, 8, 21L, "Checkup", "Medicine", "5 ml", null));
        TreatmentService service = service(db);

        assertEquals(treatment(11, 4, 8, 21L, "Checkup", "Medicine", "5 ml", null), service.findById(11));
        assertThrows(EntityNotFoundException.class, () -> service.findById(99));
        assertEquals(11L, db.parameters.get(0).get(1));
        assertEquals(99L, db.parameters.get(1).get(1));
    }

    @Test
    void findByMedicalRecordIdReturnsMatchingRowsAndBindsId() {
        Fixture db = new Fixture();
        db.treatmentRows.put(11L, row(11, 4, 8, null, "Checkup", "Medicine", null, "Notes"));
        db.treatmentRows.put(12L, row(12, 5, 8, null, "Other", "Other med", null, null));

        assertEquals(List.of(treatment(11, 4, 8, null, "Checkup", "Medicine", null, "Notes")),
                service(db).findByMedicalRecordId(4));
        assertEquals(4L, db.parameters.get(0).get(1));
        assertTrue(db.sql.get(0).contains("WHERE medical_record_id = ?"));
    }

    @Test
    void createReturnsGeneratedIdAndPersistsOptionalValues() {
        Fixture db = new Fixture();
        Treatment input = treatment(null, 4, 8, null, "Checkup", "Medicine", null, "Notes");

        Treatment created = service(db).create(input);

        assertEquals(treatment(101, 4, 8, null, "Checkup", "Medicine", null, "Notes"), created);
        assertTrue(db.sql.get(0).startsWith("INSERT INTO treatments"));
        assertEquals(4L, db.parameters.get(0).get(1));
        assertEquals(8L, db.parameters.get(0).get(2));
        assertNull(db.parameters.get(0).get(3));
        assertEquals(Timestamp.valueOf(TREATMENT_DATE), db.parameters.get(0).get(4));
        assertEquals("Checkup", db.parameters.get(0).get(5));
        assertEquals("Medicine", db.parameters.get(0).get(6));
        assertNull(db.parameters.get(0).get(7));
        assertEquals("Notes", db.parameters.get(0).get(8));
        assertEquals(1, db.commits);
        assertEquals(db.statementsCreated, db.statementsClosed);
        assertEquals(db.resultSetsCreated, db.resultSetsClosed);
    }

    @Test
    void linkedTreatmentAndAppointmentCompletionCommitTogether() {
        Fixture db = new Fixture();
        db.appointmentRows.put(51L, appointmentRow(51, "ACCEPTED"));

        Treatment created = service(db).create(treatment(null, 4, 8, 51L, "Checkup", "Medicine", null, "Notes"));

        assertEquals(101L, created.id());
        assertEquals(51L, created.appointmentId());
        assertEquals("COMPLETED", db.appointmentRows.get(51L).get("status"));
        assertEquals(1, db.treatmentRows.size());
        assertEquals(1, db.commits);
        assertEquals(0, db.rollbacks);
        assertEquals(1, db.connectionsOpened);
        assertEquals(db.connectionsOpened, db.connectionsClosed);
        assertEquals(List.of("SELECT", "INSERT", "SELECT", "UPDATE"), db.operationKinds);
    }

    @Test
    void failedTreatmentInsertRollsBackAndLeavesAppointmentAccepted() {
        Fixture db = new Fixture();
        db.appointmentRows.put(51L, appointmentRow(51, "ACCEPTED"));
        db.failTreatmentInsert = true;

        TransactionException failure = assertThrows(TransactionException.class,
                () -> service(db).create(treatment(null, 4, 8, 51L, "Checkup", "Medicine", null, null)));

        assertEquals(TransactionException.Outcome.NOT_COMMITTED, failure.getOutcome());
        assertEquals("ACCEPTED", db.appointmentRows.get(51L).get("status"));
        assertTrue(db.treatmentRows.isEmpty());
        assertEquals(0, db.commits);
        assertEquals(1, db.rollbacks);
    }

    @Test
    void failedAppointmentCompletionRollsBackCreatedTreatment() {
        Fixture db = new Fixture();
        db.appointmentRows.put(51L, appointmentRow(51, "ACCEPTED"));
        db.failAppointmentCompletion = true;

        assertThrows(ConflictException.class,
                () -> service(db).create(treatment(null, 4, 8, 51L, "Checkup", "Medicine", null, null)));

        assertEquals("ACCEPTED", db.appointmentRows.get(51L).get("status"));
        assertTrue(db.treatmentRows.isEmpty());
        assertEquals(0, db.commits);
        assertEquals(1, db.rollbacks);
    }

    @Test
    void linkedTreatmentRequiresAcceptedAppointmentBeforeInsert() {
        Fixture db = new Fixture();
        db.appointmentRows.put(51L, appointmentRow(51, "PENDING"));

        assertThrows(ConflictException.class,
                () -> service(db).create(treatment(null, 4, 8, 51L, "Checkup", "Medicine", null, null)));

        assertTrue(db.treatmentRows.isEmpty());
        assertEquals("PENDING", db.appointmentRows.get(51L).get("status"));
        assertTrue(db.sql.stream().noneMatch(statement -> statement.startsWith("INSERT INTO treatments")));
        assertEquals(1, db.rollbacks);
    }

    @Test
    void linkedTreatmentIsRejectedForEveryOtherTerminalAppointmentState() {
        for (AppointmentStatus status : List.of(AppointmentStatus.REJECTED,
                AppointmentStatus.CANCELLED, AppointmentStatus.COMPLETED)) {
            Fixture db = new Fixture();
            db.appointmentRows.put(51L, appointmentRow(51, status.name()));

            assertThrows(ConflictException.class,
                    () -> service(db).create(treatment(null, 4, 8, 51L, "Checkup", "Medicine", null, null)),
                    "state=" + status);

            assertTrue(db.treatmentRows.isEmpty(), "treatment committed for state=" + status);
            assertEquals(status.name(), db.appointmentRows.get(51L).get("status"));
            assertTrue(db.sql.stream().noneMatch(statement -> statement.startsWith("INSERT INTO treatments")));
            assertEquals(0, db.commits);
            assertEquals(1, db.rollbacks);
        }
    }

    @Test
    void appointmentUpdateSqlFailureRollsBackTreatmentAndPreservesAppointment() {
        Fixture db = new Fixture();
        db.appointmentRows.put(51L, appointmentRow(51, "ACCEPTED"));
        db.failAppointmentCompletionSql = true;

        TransactionException failure = assertThrows(TransactionException.class,
                () -> service(db).create(treatment(null, 4, 8, 51L, "Checkup", "Medicine", null, null)));

        assertEquals(TransactionException.Outcome.NOT_COMMITTED, failure.getOutcome());
        assertInstanceOf(DataAccessException.class, failure.getCause());
        assertTrue(db.treatmentRows.isEmpty());
        assertEquals("ACCEPTED", db.appointmentRows.get(51L).get("status"));
        assertEquals(0, db.commits);
        assertEquals(1, db.rollbacks);
        assertEquals(List.of("SELECT", "INSERT", "SELECT", "UPDATE"), db.operationKinds);
    }

    @Test
    void unlinkedTreatmentRetainsExistingCreationBehavior() {
        Fixture db = new Fixture();
        db.appointmentRows.put(51L, appointmentRow(51, "ACCEPTED"));

        Treatment created = service(db).create(treatment(null, 4, 8, null, "Checkup", "Medicine", null, null));

        assertNotNull(created.id());
        assertNull(created.appointmentId());
        assertEquals(1, db.treatmentRows.size());
        assertEquals("ACCEPTED", db.appointmentRows.get(51L).get("status"));
        assertEquals(1, db.commits);
        assertEquals(0, db.rollbacks);
        assertTrue(db.sql.stream().noneMatch(statement -> statement.startsWith("SELECT id, animal_id")));
    }

    @Test
    void validatesRequiredIdsFieldsAndNewRecordIdentityBeforeJdbc() {
        Fixture db = new Fixture();
        TreatmentService service = service(db);

        assertThrows(ValidationException.class, () -> service.findById(0));
        assertThrows(ValidationException.class, () -> service.findByMedicalRecordId(-1));
        assertThrows(ValidationException.class, () -> service.create(null));
        assertThrows(ValidationException.class,
                () -> service.create(treatment(null, 0, 8, null, "Dx", "Med", null, null)));
        assertThrows(ValidationException.class,
                () -> service.create(treatment(null, 4, 0, null, "Dx", "Med", null, null)));
        assertThrows(ValidationException.class,
                () -> service.create(treatment(null, 4, 8, 0L, "Dx", "Med", null, null)));
        assertThrows(ValidationException.class,
                () -> service.create(treatment(null, 4, 8, null, " ", "Med", null, null)));
        assertThrows(ValidationException.class,
                () -> service.create(treatment(1, 4, 8, null, "Dx", "Med", null, null)));
        assertTrue(db.sql.isEmpty());
    }

    @Test
    void jdbcFailuresPropagateAsDataAccessException() {
        Fixture db = new Fixture();
        db.failQueries = true;
        assertThrows(DataAccessException.class, () -> service(db).findById(11));
    }

    private static TreatmentService service(Fixture db) {
        JdbcExecutor jdbc = new JdbcExecutor(db::openConnection);
        return new TreatmentService(jdbc);
    }

    private static Treatment treatment(Integer id, long medicalRecordId, long veterinarianId, Long appointmentId,
            String diagnosis, String medication, String dosage, String notes) {
        return new Treatment(id == null ? null : id.longValue(), medicalRecordId, veterinarianId, appointmentId,
                TREATMENT_DATE, diagnosis, medication, dosage, notes);
    }

    private static LinkedHashMap<String, Object> row(long id, long medicalRecordId, long veterinarianId,
            Long appointmentId, String diagnosis, String medication, String dosage, String notes) {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("medical_record_id", medicalRecordId);
        row.put("veterinarian_id", veterinarianId);
        row.put("appointment_id", appointmentId);
        row.put("treatment_date", Timestamp.valueOf(TREATMENT_DATE));
        row.put("diagnosis", diagnosis);
        row.put("medication", medication);
        row.put("dosage", dosage);
        row.put("clinical_notes", notes);
        return row;
    }

    private static LinkedHashMap<String, Object> appointmentRow(long id, String status) {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("animal_id", 10L);
        row.put("owner_id", 20L);
        row.put("veterinarian_id", 8L);
        row.put("scheduled_at", Timestamp.valueOf(TREATMENT_DATE.plusDays(1)));
        row.put("reason", "Consultation");
        row.put("status", status);
        row.put("rejection_reason", "REJECTED".equals(status) ? "No availability" : null);
        row.put("created_at", Timestamp.valueOf(TREATMENT_DATE.minusDays(1)));
        row.put("updated_at", Timestamp.valueOf(TREATMENT_DATE.minusHours(1)));
        return row;
    }

    private static final class Fixture {
        private final Map<Long, LinkedHashMap<String, Object>> treatmentRows = new LinkedHashMap<>();
        private final Map<Long, LinkedHashMap<String, Object>> appointmentRows = new LinkedHashMap<>();
        private final List<String> sql = new ArrayList<>();
        private final List<Map<Integer, Object>> parameters = new ArrayList<>();
        private final List<String> operationKinds = new ArrayList<>();
        private int statementsCreated;
        private int statementsClosed;
        private int resultSetsCreated;
        private int resultSetsClosed;
        private int commits;
        private int rollbacks;
        private int connectionsOpened;
        private int connectionsClosed;
        private long nextTreatmentId = 101;
        private long generatedId;
        private Map<Long, LinkedHashMap<String, Object>> treatmentSnapshot;
        private Map<Long, LinkedHashMap<String, Object>> appointmentSnapshot;
        private boolean autoCommit = true;
        private boolean failQueries;
        private boolean failTreatmentInsert;
        private boolean failAppointmentCompletion;
        private boolean failAppointmentCompletionSql;

        private Connection openConnection() {
            connectionsOpened++;
            return proxy(Connection.class, (proxy, method, args) -> switch (method.getName()) {
                case "prepareStatement" -> {
                    String query = (String) args[0];
                    sql.add(query);
                    statementsCreated++;
                    yield statement(query);
                }
                case "createStatement" -> throw new AssertionError("PreparedStatement is required");
                case "getAutoCommit" -> autoCommit;
                case "setAutoCommit" -> {
                    autoCommit = (boolean) args[0];
                    if (!autoCommit) {
                        treatmentSnapshot = copyRows(treatmentRows);
                        appointmentSnapshot = copyRows(appointmentRows);
                    }
                    yield null;
                }
                case "commit" -> { commits++; yield null; }
                case "rollback" -> {
                    rollbacks++;
                    treatmentRows.clear();
                    treatmentRows.putAll(copyRows(treatmentSnapshot));
                    appointmentRows.clear();
                    appointmentRows.putAll(copyRows(appointmentSnapshot));
                    yield null;
                }
                case "close" -> { connectionsClosed++; yield null; }
                default -> defaultValue(method.getReturnType());
            });
        }

        private PreparedStatement statement(String query) {
            Map<Integer, Object> bound = new LinkedHashMap<>();
            parameters.add(bound);
            return proxy(PreparedStatement.class, (proxy, method, args) -> switch (method.getName()) {
                case "setLong", "setString", "setTimestamp" -> { bound.put((Integer) args[0], args[1]); yield null; }
                case "setNull" -> { bound.put((Integer) args[0], null); yield null; }
                case "executeQuery" -> {
                    if (failQueries) throw new SQLException("planned query failure");
                    operationKinds.add("SELECT");
                    yield resultSet(select(query, bound));
                }
                case "executeUpdate" -> executeUpdate(query, bound);
                case "getGeneratedKeys" -> resultSet(List.of(Map.of("id", generatedId)));
                case "close" -> { statementsClosed++; yield null; }
                default -> defaultValue(method.getReturnType());
            });
        }

        private List<LinkedHashMap<String, Object>> select(String query, Map<Integer, Object> bound) {
            if (query.contains("FROM appointments WHERE id = ?")) {
                return selectedRow(appointmentRows, ((Number) bound.get(1)).longValue());
            }
            if (query.contains("FROM treatments WHERE id = ?")) {
                return selectedRow(treatmentRows, ((Number) bound.get(1)).longValue());
            }
            if (query.contains("WHERE medical_record_id = ?")) {
                long medicalRecordId = ((Number) bound.get(1)).longValue();
                List<LinkedHashMap<String, Object>> selected = new ArrayList<>();
                treatmentRows.values().stream()
                        .filter(row -> ((Number) row.get("medical_record_id")).longValue() == medicalRecordId)
                        .forEach(row -> selected.add(new LinkedHashMap<>(row)));
                return selected;
            }
            throw new AssertionError("Unexpected query SQL: " + query);
        }

        private List<LinkedHashMap<String, Object>> selectedRow(
                Map<Long, LinkedHashMap<String, Object>> source, long id) {
            List<LinkedHashMap<String, Object>> selected = new ArrayList<>();
            LinkedHashMap<String, Object> found = source.get(id);
            if (found != null) selected.add(new LinkedHashMap<>(found));
            return selected;
        }

        private int executeUpdate(String query, Map<Integer, Object> bound) throws SQLException {
            if (query.startsWith("INSERT INTO treatments")) {
                operationKinds.add("INSERT");
                if (failTreatmentInsert) throw new SQLException("planned treatment insert failure");
                generatedId = nextTreatmentId++;
                boolean withDate = query.contains("treatment_date,");
                int offset = withDate ? 1 : 0;
                treatmentRows.put(generatedId, row(generatedId, ((Number) bound.get(1)).longValue(),
                        ((Number) bound.get(2)).longValue(), (Long) bound.get(3),
                        (String) bound.get(4 + offset), (String) bound.get(5 + offset),
                        (String) bound.get(6 + offset), (String) bound.get(7 + offset)));
                return 1;
            }
            if (query.startsWith("UPDATE appointments")) {
                operationKinds.add("UPDATE");
                if (failAppointmentCompletionSql) throw new SQLException("planned appointment update SQL failure");
                if (failAppointmentCompletion) return 0;
                LinkedHashMap<String, Object> current = appointmentRows.get(((Number) bound.get(3)).longValue());
                if (current == null || !bound.get(4).equals(current.get("status"))) return 0;
                current.put("status", bound.get(1));
                return 1;
            }
            throw new AssertionError("Unexpected SQL update: " + query);
        }

        private Map<Long, LinkedHashMap<String, Object>> copyRows(
                Map<Long, LinkedHashMap<String, Object>> source) {
            Map<Long, LinkedHashMap<String, Object>> copy = new LinkedHashMap<>();
            if (source != null) source.forEach((id, value) -> copy.put(id, new LinkedHashMap<>(value)));
            return copy;
        }

        private ResultSet resultSet(List<? extends Map<String, Object>> selected) {
            resultSetsCreated++;
            AtomicInteger cursor = new AtomicInteger(-1);
            AtomicBoolean lastWasNull = new AtomicBoolean();
            return proxy(ResultSet.class, (proxy, method, args) -> switch (method.getName()) {
                case "next" -> cursor.incrementAndGet() < selected.size();
                case "getLong", "getString", "getTimestamp" -> {
                    Map<String, Object> current = selected.get(cursor.get());
                    Object value = args[0] instanceof Integer column
                            ? new ArrayList<>(current.values()).get(column - 1) : current.get((String) args[0]);
                    lastWasNull.set(value == null);
                    if (method.getName().equals("getLong")) yield value == null ? 0L : ((Number) value).longValue();
                    yield value;
                }
                case "wasNull" -> lastWasNull.get();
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
