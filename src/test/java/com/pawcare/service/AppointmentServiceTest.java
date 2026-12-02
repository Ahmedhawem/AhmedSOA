package com.pawcare.service;

import com.pawcare.dao.AppointmentDao;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ConflictException;
import com.pawcare.exception.DataAccessException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.ValidationException;
import com.pawcare.exception.TransactionException;
import com.pawcare.model.Appointment;
import com.pawcare.model.AppointmentStatus;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** JDBC proxy tests; they do not verify live MySQL locking or concurrency behavior. */
class AppointmentServiceTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 1, 1, 12, 0);
    private static final LocalDateTime CREATED = LocalDateTime.of(2025, 12, 1, 10, 0);
    private static final LocalDateTime UPDATED = LocalDateTime.of(2025, 12, 1, 10, 5);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T12:00:00Z"), ZoneOffset.UTC);

    @Test
    void lookupsReturnAppointmentsAndMissingIdUsesNotFound() {
        Fixture db = new Fixture();
        db.rows.put(31L, row(31, 10, 20, 30, NOW.plusDays(2), "Checkup", "PENDING", null));
        db.rows.put(32L, row(32, 11, 20, 30, NOW.plusDays(3), "Vaccination", "ACCEPTED", null));
        AppointmentService service = service(db);

        assertEquals(31L, service.findById(31).id());
        assertThrows(EntityNotFoundException.class, () -> service.findById(999));
        assertEquals(2, service.findByOwnerId(20).size());
        assertEquals(2, service.findByVeterinarianId(30).size());
        assertEquals(20L, db.parameters.get(2).get(1));
        assertEquals(30L, db.parameters.get(3).get(1));
    }

    @Test
    void createPersistsFuturePendingAppointmentInsideSharedTransaction() {
        Fixture db = new Fixture();
        Appointment created = service(db).create(draft(10, 20, 30, NOW.plusDays(2), "Annual exam"));

        assertEquals(101L, created.id());
        assertEquals(AppointmentStatus.PENDING, created.status());
        assertNull(created.rejectionReason());
        assertEquals(Timestamp.valueOf(NOW.plusDays(2)), db.parameters.get(1).get(4));
        assertEquals(1, db.commits);
        assertEquals(1, db.connectionsClosed);
        assertEquals(db.statementsCreated, db.statementsClosed);
        assertEquals(db.resultSetsCreated, db.resultSetsClosed);
    }

    @Test
    void createRejectsPastInvalidAndNonPendingAppointmentsBeforeJdbc() {
        Fixture db = new Fixture();
        AppointmentService service = service(db);

        assertThrows(ValidationException.class, () -> service.findById(0));
        assertThrows(ValidationException.class, () -> service.findByOwnerId(-1));
        assertThrows(ValidationException.class, () -> service.findByVeterinarianId(0));
        assertThrows(ValidationException.class, () -> service.create(null));
        assertThrows(ValidationException.class,
                () -> service.create(draft(10, 20, 30, NOW, "Checkup")));
        assertThrows(ValidationException.class,
                () -> service.create(draft(0, 20, 30, NOW.plusDays(1), "Checkup")));
        assertThrows(ValidationException.class,
                () -> service.create(draft(10, 20, 30, NOW.plusDays(1), "  ")));
        assertThrows(ValidationException.class,
                () -> service.create(new Appointment(null, 10L, 20L, 30L, NOW.plusDays(1), "Exam",
                        AppointmentStatus.ACCEPTED, null, null, null)));
        assertTrue(db.sql.isEmpty());
    }

    @Test
    void acceptsPendingAppointmentAndRejectsInvalidOrStaleTransitions() {
        Fixture db = new Fixture();
        db.rows.put(31L, row(31, 10, 20, 30, NOW.plusDays(2), "Checkup", "PENDING", null));
        AppointmentService service = service(db);

        assertTrue(service.accept(31));
        assertEquals("ACCEPTED", db.rows.get(31L).get("status"));
        assertThrows(ConflictException.class, () -> service.accept(31));
        assertThrows(EntityNotFoundException.class, () -> service.reject(999, "Reason"));
        assertThrows(ValidationException.class, () -> service.reject(31, " "));
    }

    @Test
    void acceptanceLocksVeterinarianThenSharedAnimalThenTargetAndChecksConflictsOnOneConnection() {
        Fixture db = new Fixture();
        db.rows.put(31L, row(31, 10, 20, 30, NOW.plusDays(2), "Checkup", "PENDING", null));

        assertTrue(service(db).accept(31));

        assertEquals("ACCEPTED", db.rows.get(31L).get("status"));
        assertEquals(1, db.commits);
        assertEquals(0, db.rollbacks);
        assertEquals(1, db.connectionsOpened);
        assertTrue(db.statementConnections.stream().allMatch(connection -> connection == db.statementConnections.get(0)));
        assertTrue(db.sql.get(0).contains("FROM appointments WHERE id = ?")
                && !db.sql.get(0).contains("FOR UPDATE"));
        assertTrue(db.sql.get(1).contains("FROM veterinarian_profiles WHERE user_id = ? FOR UPDATE"));
        assertTrue(db.sql.get(2).contains("FROM animals WHERE id = ? FOR UPDATE"));
        assertTrue(db.sql.get(3).contains("FROM appointments WHERE id = ? FOR UPDATE"));
        assertTrue(db.sql.get(4).contains("status = 'ACCEPTED'")
                && db.sql.get(4).contains("LIMIT 1 FOR UPDATE"));
        assertTrue(db.sql.get(5).startsWith("UPDATE appointments"));
        assertEquals(10L, db.parameters.get(2).get(1));
        assertEquals(31L, db.parameters.get(3).get(1));
        assertEquals(30L, db.parameters.get(4).get(1));
        assertEquals(Timestamp.valueOf(NOW.plusDays(2).minusMinutes(30)), db.parameters.get(4).get(3));
        assertEquals(Timestamp.valueOf(NOW.plusDays(2).plusMinutes(30)), db.parameters.get(4).get(4));
    }

    @Test
    void acceptanceRollsBackOnConflictMissingVeterinarianOrStatusUpdateFailure() {
        Fixture conflict = new Fixture();
        conflict.rows.put(31L, row(31, 10, 20, 30, NOW.plusHours(2), "Checkup", "PENDING", null));
        conflict.rows.put(32L, row(32, 11, 21, 30, NOW.plusHours(2).plusMinutes(29), "Exam", "ACCEPTED", null));
        assertThrows(ConflictException.class, () -> service(conflict).accept(31));
        assertEquals("PENDING", conflict.rows.get(31L).get("status"));
        assertEquals(0, conflict.commits);
        assertEquals(1, conflict.rollbacks);

        Fixture missingVet = new Fixture();
        missingVet.veterinarianProfiles.clear();
        missingVet.rows.put(31L, row(31, 10, 20, 30, NOW.plusDays(2), "Checkup", "PENDING", null));
        assertThrows(EntityNotFoundException.class, () -> service(missingVet).accept(31));
        assertEquals("PENDING", missingVet.rows.get(31L).get("status"));
        assertEquals(0, missingVet.commits);
        assertEquals(1, missingVet.rollbacks);

        Fixture updateFailure = new Fixture();
        updateFailure.rows.put(31L, row(31, 10, 20, 30, NOW.plusDays(2), "Checkup", "PENDING", null));
        updateFailure.failStatusUpdate = true;
        assertThrows(TransactionException.class, () -> service(updateFailure).accept(31));
        assertEquals("PENDING", updateFailure.rows.get(31L).get("status"));
        assertEquals(0, updateFailure.commits);
        assertEquals(1, updateFailure.rollbacks);
    }

    @Test
    void acceptanceAllowsExactlyThirtyMinutesAndNonConflictingStatuses() {
        Fixture db = new Fixture();
        db.rows.put(31L, row(31, 10, 20, 30, NOW.plusHours(2), "Checkup", "ACCEPTED", null));
        db.rows.put(32L, row(32, 11, 21, 30, NOW.plusHours(2).plusMinutes(30), "Exam", "PENDING", null));
        db.rows.put(33L, row(33, 12, 22, 30, NOW.plusHours(2).plusMinutes(10), "Exam", "CANCELLED", null));

        assertTrue(service(db).accept(32));
        assertEquals("ACCEPTED", db.rows.get(32L).get("status"));
        assertEquals(1, db.commits);
        assertEquals(0, db.rollbacks);
    }

    @Test
    void rejectionStoresRequiredReasonAndMovesOnlyPendingRequest() {
        Fixture db = new Fixture();
        db.rows.put(31L, row(31, 10, 20, 30, NOW.plusDays(2), "Checkup", "PENDING", null));

        assertTrue(service(db).reject(31, "Clinic unavailable"));
        assertEquals("REJECTED", db.rows.get(31L).get("status"));
        assertEquals("Clinic unavailable", db.rows.get(31L).get("rejection_reason"));
    }

    @Test
    void ownerCancellationAllowsExactlyTwentyFourHoursButRejectsLess() {
        Fixture db = new Fixture();
        db.rows.put(31L, row(31, 10, 20, 30, NOW.plusHours(24), "Checkup", "PENDING", null));
        db.rows.put(32L, row(32, 11, 20, 30, NOW.plusHours(23).plusMinutes(59), "Checkup", "ACCEPTED", null));
        AppointmentService service = service(db);

        assertTrue(service.cancelByOwner(31));
        assertEquals("CANCELLED", db.rows.get(31L).get("status"));
        assertThrows(ConflictException.class, () -> service.cancelByOwner(32));
    }

    @Test
    void veterinarianCancellationHasNoOwnerTwentyFourHourLimit() {
        Fixture db = new Fixture();
        db.rows.put(31L, row(31, 10, 20, 30, NOW.plusMinutes(5), "Checkup", "ACCEPTED", null));

        assertTrue(service(db).cancelByVeterinarian(31));
        assertEquals("CANCELLED", db.rows.get(31L).get("status"));
    }

    @Test
    void acceptedAppointmentsConflictWithinThirtyMinuteWindow() {
        Fixture db = new Fixture();
        db.rows.put(31L, row(31, 10, 20, 30, NOW.plusHours(2), "Checkup", "ACCEPTED", null));
        AppointmentService service = service(db);

        assertThrows(ConflictException.class,
                () -> service.create(draft(11, 21, 30, NOW.plusHours(2).plusMinutes(29), "Exam")));
        db.rows.put(32L, row(32, 11, 21, 30, NOW.plusHours(2).plusMinutes(20), "Exam", "PENDING", null));
        assertThrows(ConflictException.class, () -> service.accept(32));
        assertEquals(AppointmentStatus.PENDING.name(), db.rows.get(32L).get("status"));
    }

    @Test
    void jdbcFailuresRemainDataAccessExceptions() {
        Fixture db = new Fixture();
        db.failQueries = true;
        assertThrows(DataAccessException.class, () -> service(db).findById(31));
    }

    private static AppointmentService service(Fixture db) {
        JdbcExecutor jdbc = new JdbcExecutor(db::openConnection);
        return new AppointmentService(jdbc, new AppointmentDao(jdbc), CLOCK);
    }

    private static Appointment draft(long animal, long owner, long veterinarian, LocalDateTime scheduledAt,
            String reason) {
        return new Appointment(null, animal, owner, veterinarian, scheduledAt, reason,
                AppointmentStatus.PENDING, null, null, null);
    }

    private static LinkedHashMap<String, Object> row(long id, long animal, long owner, long veterinarian,
            LocalDateTime scheduledAt, String reason, String status, String rejectionReason) {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("animal_id", animal);
        row.put("owner_id", owner);
        row.put("veterinarian_id", veterinarian);
        row.put("scheduled_at", Timestamp.valueOf(scheduledAt));
        row.put("reason", reason);
        row.put("status", status);
        row.put("rejection_reason", rejectionReason);
        row.put("created_at", Timestamp.valueOf(CREATED));
        row.put("updated_at", Timestamp.valueOf(UPDATED));
        return row;
    }

    private static final class Fixture {
        private final Map<Long, LinkedHashMap<String, Object>> rows = new LinkedHashMap<>();
        private final Set<Long> veterinarianProfiles = new java.util.HashSet<>(Set.of(30L));
        private final Set<Long> animals = new java.util.HashSet<>(Set.of(10L, 11L, 12L));
        private final List<String> sql = new ArrayList<>();
        private final List<Map<Integer, Object>> parameters = new ArrayList<>();
        private final List<Connection> statementConnections = new ArrayList<>();
        private int statementsCreated;
        private int statementsClosed;
        private int resultSetsCreated;
        private int resultSetsClosed;
        private int commits;
        private int rollbacks;
        private int connectionsOpened;
        private int connectionsClosed;
        private long nextId = 101;
        private long generatedId;
        private boolean autoCommit = true;
        private boolean failQueries;
        private boolean failStatusUpdate;

        private Connection openConnection() {
            connectionsOpened++;
            Connection[] connectionHolder = new Connection[1];
            connectionHolder[0] = proxy(Connection.class, (proxy, method, args) -> switch (method.getName()) {
                case "prepareStatement" -> {
                    String query = (String) args[0];
                    sql.add(query);
                    statementConnections.add(connectionHolder[0]);
                    statementsCreated++;
                    yield preparedStatement(query);
                }
                case "createStatement" -> throw new AssertionError("PreparedStatement is required");
                case "getAutoCommit" -> autoCommit;
                case "setAutoCommit" -> { autoCommit = (boolean) args[0]; yield null; }
                case "commit" -> { commits++; yield null; }
                case "rollback" -> { rollbacks++; yield null; }
                case "close" -> { connectionsClosed++; yield null; }
                default -> defaultValue(method.getReturnType());
            });
            return connectionHolder[0];
        }

        private PreparedStatement preparedStatement(String query) {
            Map<Integer, Object> bound = new LinkedHashMap<>();
            parameters.add(bound);
            return proxy(PreparedStatement.class, (proxy, method, args) -> switch (method.getName()) {
                case "setLong", "setString", "setTimestamp" -> { bound.put((Integer) args[0], args[1]); yield null; }
                case "setNull" -> { bound.put((Integer) args[0], null); yield null; }
                case "executeQuery" -> {
                    if (failQueries) throw new SQLException("planned query failure");
                    yield resultSet(select(query, bound));
                }
                case "executeUpdate" -> executeUpdate(query, bound);
                case "getGeneratedKeys" -> resultSet(List.of(Map.of("generated_id", generatedId)));
                case "close" -> { statementsClosed++; yield null; }
                default -> defaultValue(method.getReturnType());
            });
        }

        private List<LinkedHashMap<String, Object>> select(String query, Map<Integer, Object> bound) {
            List<LinkedHashMap<String, Object>> selected = new ArrayList<>();
            if (query.contains("FROM veterinarian_profiles")) {
                long vetId = ((Number) bound.get(1)).longValue();
                if (veterinarianProfiles.contains(vetId)) {
                    LinkedHashMap<String, Object> profile = new LinkedHashMap<>();
                    profile.put("user_id", vetId);
                    selected.add(profile);
                }
            } else if (query.contains("FROM animals WHERE id = ? FOR UPDATE")) {
                long animalId = ((Number) bound.get(1)).longValue();
                if (animals.contains(animalId)) {
                    LinkedHashMap<String, Object> animal = new LinkedHashMap<>();
                    animal.put("id", animalId);
                    animal.put("owner_id", 20L);
                    animal.put("name", "Milo");
                    animal.put("species_code", "DOG");
                    animal.put("breed_code", "MIXED");
                    animal.put("birth_date", null);
                    animal.put("sex", "UNKNOWN");
                    animal.put("weight_kg", null);
                    animal.put("active", true);
                    animal.put("created_at", Timestamp.valueOf(CREATED));
                    selected.add(animal);
                }
            } else if (query.contains("status = 'ACCEPTED'")) {
                long vetId = ((Number) bound.get(1)).longValue();
                long excludedId = ((Number) bound.get(2)).longValue();
                Timestamp from = (Timestamp) bound.get(3);
                Timestamp to = (Timestamp) bound.get(4);
                rows.values().stream().filter(row -> ((Number) row.get("veterinarian_id")).longValue() == vetId
                                && ((Number) row.get("id")).longValue() != excludedId
                                && "ACCEPTED".equals(row.get("status"))
                                && ((Timestamp) row.get("scheduled_at")).after(from)
                                && ((Timestamp) row.get("scheduled_at")).before(to))
                        .findFirst().ifPresent(row -> {
                            LinkedHashMap<String, Object> conflict = new LinkedHashMap<>();
                            conflict.put("id", row.get("id"));
                            selected.add(conflict);
                        });
            } else if (query.contains("WHERE id = ?")) {
                LinkedHashMap<String, Object> found = rows.get(((Number) bound.get(1)).longValue());
                if (found != null) selected.add(new LinkedHashMap<>(found));
            } else if (query.contains("WHERE owner_id = ?")) {
                long ownerId = ((Number) bound.get(1)).longValue();
                rows.values().stream().filter(row -> ((Number) row.get("owner_id")).longValue() == ownerId)
                        .forEach(row -> selected.add(new LinkedHashMap<>(row)));
            } else if (query.contains("WHERE veterinarian_id = ?")) {
                long vetId = ((Number) bound.get(1)).longValue();
                rows.values().stream().filter(row -> ((Number) row.get("veterinarian_id")).longValue() == vetId)
                        .forEach(row -> selected.add(new LinkedHashMap<>(row)));
            }
            return selected;
        }

        private int executeUpdate(String query, Map<Integer, Object> bound) throws SQLException {
            if (query.startsWith("INSERT INTO appointments")) {
                generatedId = nextId++;
                rows.put(generatedId, row(generatedId, ((Number) bound.get(1)).longValue(),
                        ((Number) bound.get(2)).longValue(), ((Number) bound.get(3)).longValue(),
                        ((Timestamp) bound.get(4)).toLocalDateTime(), (String) bound.get(5), "PENDING", null));
                return 1;
            }
            if (query.startsWith("UPDATE appointments")) {
                if (failStatusUpdate) throw new SQLException("planned appointment status update failure");
                LinkedHashMap<String, Object> existing = rows.get(((Number) bound.get(3)).longValue());
                if (existing == null || !bound.get(4).equals(existing.get("status"))) return 0;
                existing.put("status", bound.get(1));
                existing.put("rejection_reason", bound.get(2));
                return 1;
            }
            throw new AssertionError("Unexpected SQL update: " + query);
        }

        private ResultSet resultSet(List<? extends Map<String, Object>> selected) {
            resultSetsCreated++;
            AtomicInteger cursor = new AtomicInteger(-1);
            AtomicBoolean lastWasNull = new AtomicBoolean();
            return proxy(ResultSet.class, (proxy, method, args) -> switch (method.getName()) {
                case "next" -> cursor.incrementAndGet() < selected.size();
                case "getLong", "getString", "getTimestamp", "getDate", "getBigDecimal", "getBoolean" -> {
                    Map<String, Object> current = selected.get(cursor.get());
                    Object value = args[0] instanceof Integer column
                            ? new ArrayList<>(current.values()).get(column - 1) : current.get((String) args[0]);
                    lastWasNull.set(value == null);
                    if (method.getName().equals("getLong")) yield value == null ? 0L : ((Number) value).longValue();
                    if (method.getName().equals("getBoolean")) yield value != null && (Boolean) value;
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
