package com.pawcare.dao;

import com.pawcare.exception.DataAccessException;
import com.pawcare.exception.ValidationException;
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
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** JDBC proxy unit tests: these verify DAO behavior, not execution against MySQL. */
class AppointmentDaoTest {
    private static final LocalDateTime SCHEDULED = LocalDateTime.of(2026, 5, 6, 7, 30);
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 1, 2, 3, 4);
    private static final LocalDateTime UPDATED = LocalDateTime.of(2026, 1, 3, 4, 5);

    @Test
    void findByIdMapsEveryFieldIncludingNullableRejectionReason() {
        FakeDb db = new FakeDb();
        db.rows.put(31L, row(31, 10, 20, 30, SCHEDULED, "Annual checkup",
                "PENDING", null, CREATED, UPDATED));

        Appointment found = dao(db).findById(31).orElseThrow();

        assertEquals(new Appointment(31L, 10L, 20L, 30L, SCHEDULED, "Annual checkup",
                AppointmentStatus.PENDING, null, CREATED, UPDATED), found);
        assertEquals(31L, db.parameters.get(0).get(1));
        assertTrue(db.sql.get(0).contains("WHERE id = ?"));
        assertTrue(db.allPrepared);
    }

    @Test
    void mapsRejectionReasonAndEnumStatus() {
        FakeDb db = new FakeDb();
        db.rows.put(32L, row(32, 10, 20, 30, SCHEDULED, "Checkup",
                "REJECTED", "Clinic unavailable", CREATED, UPDATED));

        Appointment found = dao(db).findById(32).orElseThrow();

        assertEquals(AppointmentStatus.REJECTED, found.status());
        assertEquals("Clinic unavailable", found.rejectionReason());
    }

    @Test
    void lookupsByOwnerAndVeterinarianBindIdsAndFilterRows() {
        FakeDb db = new FakeDb();
        db.rows.put(1L, row(1, 20, 200, 300, SCHEDULED, "A", "PENDING", null, CREATED, UPDATED));
        db.rows.put(2L, row(2, 21, 200, 301, SCHEDULED.plusDays(1), "B", "ACCEPTED", null, CREATED, UPDATED));
        AppointmentDao dao = dao(db);

        assertEquals(2, dao.findByOwnerId(200).size());
        assertEquals(200L, db.parameters.get(0).get(1));
        assertEquals(1, dao.findByVeterinarianId(300).size());
        assertEquals(300L, db.parameters.get(1).get(1));
        assertTrue(db.sql.get(0).contains("WHERE owner_id = ?"));
        assertTrue(db.sql.get(1).contains("WHERE veterinarian_id = ?"));
    }

    @Test
    void findByIdReturnsEmptyWhenMissing() {
        assertTrue(dao(new FakeDb()).findById(700).isEmpty());
    }

    @Test
    void acceptanceLockLookupsUseCurrentReadSqlAndBindValues() {
        FakeDb db = new FakeDb();
        db.rows.put(31L, row(31, 10, 20, 30, SCHEDULED, "Checkup", "PENDING", null, CREATED, UPDATED));
        db.rows.put(32L, row(32, 11, 21, 30, SCHEDULED.plusMinutes(10), "Exam", "ACCEPTED", null,
                CREATED, UPDATED));
        JdbcExecutor jdbc = new JdbcExecutor(db::connection);
        AppointmentDao dao = new AppointmentDao(jdbc);

        jdbc.inTransaction(connection -> {
            assertTrue(dao.lockVeterinarianProfile(30));
            assertEquals(31L, dao.findByIdForUpdate(31).orElseThrow().id());
            assertTrue(dao.hasAcceptedAppointmentBetweenForUpdate(30, 31,
                    Timestamp.valueOf(SCHEDULED.minusMinutes(30)),
                    Timestamp.valueOf(SCHEDULED.plusMinutes(30))));
            return null;
        });

        assertTrue(db.sql.get(0).contains("FROM veterinarian_profiles WHERE user_id = ? FOR UPDATE"));
        assertTrue(db.sql.get(1).contains("FROM appointments WHERE id = ? FOR UPDATE"));
        assertTrue(db.sql.get(2).contains("status = 'ACCEPTED'")
                && db.sql.get(2).contains("LIMIT 1 FOR UPDATE"));
        assertEquals(30L, db.parameters.get(0).get(1));
        assertEquals(31L, db.parameters.get(1).get(1));
        assertEquals(30L, db.parameters.get(2).get(1));
        assertEquals(31L, db.parameters.get(2).get(2));
        assertEquals(Timestamp.valueOf(SCHEDULED.minusMinutes(30)), db.parameters.get(2).get(3));
        assertEquals(Timestamp.valueOf(SCHEDULED.plusMinutes(30)), db.parameters.get(2).get(4));
        assertEquals(1, db.commits);
        assertTrue(db.allPrepared);
    }

    @Test
    void veterinarianLockReportsMissingProfile() {
        FakeDb db = new FakeDb();
        db.veterinarianProfiles.clear();

        assertFalse(dao(db).lockVeterinarianProfile(30));
        assertTrue(db.sql.get(0).endsWith("FOR UPDATE"));
    }

    @Test
    void createPersistsPendingRequestAndReadsGeneratedIdAndDatabaseTimestamps() {
        FakeDb db = new FakeDb();
        Appointment input = new Appointment(null, 10L, 20L, 30L, SCHEDULED, "Checkup",
                AppointmentStatus.PENDING, null, null, null);

        Appointment created = dao(db).create(input);

        assertEquals(101L, created.id());
        assertEquals(AppointmentStatus.PENDING, created.status());
        assertEquals(CREATED, created.createdAt());
        assertEquals(UPDATED, created.updatedAt());
        assertEquals(10L, db.parameters.get(0).get(1));
        assertEquals(20L, db.parameters.get(0).get(2));
        assertEquals(30L, db.parameters.get(0).get(3));
        assertEquals(Timestamp.valueOf(SCHEDULED), db.parameters.get(0).get(4));
        assertEquals("Checkup", db.parameters.get(0).get(5));
        assertTrue(db.sql.get(0).startsWith("INSERT INTO appointments"));
        assertEquals(1, db.commits);
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementsClosed.get());
        assertTrue(db.resultSetsClosed.get());
        assertThrows(IllegalArgumentException.class, () -> dao(db).create(new Appointment(null, 10L, 20L, 30L,
                SCHEDULED, "Checkup", AppointmentStatus.ACCEPTED, null, null, null)));
    }

    @Test
    void updateStatusUsesCompareAndSetAndRequiresRejectionReason() {
        FakeDb db = new FakeDb();
        db.rows.put(31L, row(31, 10, 20, 30, SCHEDULED, "Checkup",
                "PENDING", null, CREATED, UPDATED));
        AppointmentDao dao = dao(db);

        assertTrue(dao.updateStatus(31, AppointmentStatus.PENDING, AppointmentStatus.REJECTED, "Fully booked"));
        assertEquals("REJECTED", db.parameters.get(0).get(1));
        assertEquals("Fully booked", db.parameters.get(0).get(2));
        assertEquals(31L, db.parameters.get(0).get(3));
        assertEquals("PENDING", db.parameters.get(0).get(4));
        assertEquals("REJECTED", db.rows.get(31L).get("status"));
        assertEquals("Fully booked", db.rows.get(31L).get("rejection_reason"));
        assertTrue(db.sql.get(0).contains("WHERE id = ? AND status = ?"));

        assertThrows(ValidationException.class, () -> dao.updateStatus(31, AppointmentStatus.PENDING,
                AppointmentStatus.REJECTED, "  "));
        assertFalse(dao.updateStatus(31, AppointmentStatus.PENDING, AppointmentStatus.ACCEPTED, null));
    }

    @Test
    void updateStatusAllowsDocumentedEdgesAndRejectsInvalidTransitions() {
        FakeDb db = new FakeDb();
        db.rows.put(31L, row(31, 10, 20, 30, SCHEDULED, "Checkup",
                "PENDING", null, CREATED, UPDATED));
        AppointmentDao dao = dao(db);

        assertTrue(dao.updateStatus(31, AppointmentStatus.PENDING, AppointmentStatus.ACCEPTED, null));
        assertTrue(dao.updateStatus(31, AppointmentStatus.ACCEPTED, AppointmentStatus.COMPLETED, null));
        assertEquals("COMPLETED", db.rows.get(31L).get("status"));
        assertNull(db.rows.get(31L).get("rejection_reason"));
        assertThrows(IllegalArgumentException.class, () -> dao.updateStatus(31, AppointmentStatus.REJECTED,
                AppointmentStatus.ACCEPTED, null));
        assertThrows(IllegalArgumentException.class, () -> dao.updateStatus(31, AppointmentStatus.PENDING,
                AppointmentStatus.COMPLETED, null));
    }

    @Test
    void jdbcErrorsAreWrappedWithoutLeakingAppointmentDetailsAndCloseResources() {
        FakeDb db = new FakeDb();
        db.failQueries = true;

        DataAccessException error = assertThrows(DataAccessException.class, () -> dao(db).findById(31));

        assertEquals("Échec d'une requête JDBC.", error.getMessage());
        assertInstanceOf(SQLException.class, error.getCause());
        assertFalse(error.getMessage().contains("Checkup"));
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementsClosed.get());
        assertTrue(db.resultSetsClosed.get());
    }

    private static AppointmentDao dao(FakeDb db) {
        return new AppointmentDao(new JdbcExecutor(db::connection));
    }

    private static LinkedHashMap<String, Object> row(long id, long animalId, long ownerId, long vetId,
            LocalDateTime scheduledAt, String reason, String status, String rejectionReason,
            LocalDateTime createdAt, LocalDateTime updatedAt) {
        LinkedHashMap<String, Object> values = new LinkedHashMap<>();
        values.put("id", id);
        values.put("animal_id", animalId);
        values.put("owner_id", ownerId);
        values.put("veterinarian_id", vetId);
        values.put("scheduled_at", Timestamp.valueOf(scheduledAt));
        values.put("reason", reason);
        values.put("status", status);
        values.put("rejection_reason", rejectionReason);
        values.put("created_at", Timestamp.valueOf(createdAt));
        values.put("updated_at", Timestamp.valueOf(updatedAt));
        return values;
    }

    private static final class FakeDb {
        private final Map<Long, LinkedHashMap<String, Object>> rows = new LinkedHashMap<>();
        private final java.util.Set<Long> veterinarianProfiles = new java.util.HashSet<>(java.util.Set.of(30L));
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
            if (query.startsWith("INSERT")) {
                long id = nextId++;
                LocalDateTime scheduledAt = ((Timestamp) p.get(4)).toLocalDateTime();
                rows.put(id, row(id, ((Number) p.get(1)).longValue(), ((Number) p.get(2)).longValue(),
                        ((Number) p.get(3)).longValue(), scheduledAt, (String) p.get(5), "PENDING", null,
                        CREATED, UPDATED));
                return 1;
            }
            if (query.startsWith("UPDATE")) {
                long id = ((Number) p.get(3)).longValue();
                LinkedHashMap<String, Object> existing = rows.get(id);
                if (existing == null || !p.get(4).equals(existing.get("status"))) return 0;
                existing.put("status", p.get(1));
                existing.put("rejection_reason", p.get(2));
                return 1;
            }
            throw new AssertionError("Unexpected update SQL: " + query);
        }

        private List<Map<String, Object>> select(String query, Map<Integer, Object> p) {
            if (query.contains("FROM veterinarian_profiles")) {
                long vetId = ((Number) p.get(1)).longValue();
                if (!veterinarianProfiles.contains(vetId)) return List.of();
                return List.of(Map.of("user_id", vetId));
            }
            if (query.contains("status = 'ACCEPTED'")) {
                long vetId = ((Number) p.get(1)).longValue();
                long excludedId = ((Number) p.get(2)).longValue();
                Timestamp from = (Timestamp) p.get(3);
                Timestamp to = (Timestamp) p.get(4);
                return rows.values().stream().filter(row -> ((Number) row.get("veterinarian_id")).longValue() == vetId
                                && ((Number) row.get("id")).longValue() != excludedId
                                && "ACCEPTED".equals(row.get("status"))
                                && ((Timestamp) row.get("scheduled_at")).after(from)
                                && ((Timestamp) row.get("scheduled_at")).before(to))
                        .map(row -> Map.<String, Object>of("id", row.get("id"))).limit(1).toList();
            }
            if (query.contains("WHERE id = ?")) {
                Map<String, Object> match = rows.get(((Number) p.get(1)).longValue());
                return match == null ? List.of() : List.of(match);
            }
            String filterColumn = query.contains("WHERE owner_id = ?") ? "owner_id"
                    : query.contains("WHERE veterinarian_id = ?") ? "veterinarian_id" : null;
            if (filterColumn != null) {
                long wanted = ((Number) p.get(1)).longValue();
                return rows.values().stream()
                        .filter(value -> ((Number) value.get(filterColumn)).longValue() == wanted)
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
