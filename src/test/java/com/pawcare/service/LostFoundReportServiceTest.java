package com.pawcare.service;

import com.pawcare.dao.JdbcExecutor;
import com.pawcare.dao.LostFoundReportDao;
import com.pawcare.exception.ConflictException;
import com.pawcare.exception.DataAccessException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.ValidationException;
import com.pawcare.model.LostFoundReport;
import com.pawcare.model.ModerationStatus;
import com.pawcare.model.ReportStatus;
import com.pawcare.model.ReportType;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** JDBC proxy tests for the service and DAO contract, not real MySQL integration tests. */
class LostFoundReportServiceTest {
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 2, 3, 10, 11, 12);
    private static final LocalDateTime UPDATED = LocalDateTime.of(2026, 2, 4, 11, 12, 13);
    private static final LocalDate EVENT_DATE = LocalDate.of(2026, 2, 1);

    @Test
    void createDelegatesValidInitialReportAndReadsPersistedValues() {
        Fixture db = new Fixture();
        LostFoundReport input = report(null, 21, ReportType.LOST, ReportStatus.LOST,
                ModerationStatus.PENDING_REVIEW, null, null, null, EVENT_DATE);

        LostFoundReport created = service(db).create(input);

        assertEquals(101L, created.id());
        assertEquals(21L, created.reporterId());
        assertEquals(ReportType.LOST, created.reportType());
        assertEquals(ReportStatus.LOST, created.status());
        assertEquals(ModerationStatus.PENDING_REVIEW, created.moderationStatus());
        assertEquals(EVENT_DATE, created.eventDate());
        assertEquals(CREATED, created.createdAt());
        assertEquals(UPDATED, created.updatedAt());
        assertTrue(db.sql.get(0).startsWith("INSERT INTO lost_found_reports"));
        assertEquals(21L, db.parameters.get(0).get(1));
        assertEquals("LOST", db.parameters.get(0).get(2));
        assertEquals(Date.valueOf(EVENT_DATE), db.parameters.get(0).get(8));
        assertEquals("LOST", db.parameters.get(0).get(11));
        assertEquals(1, db.commits.get());
        assertEquals(1, db.connectionCloseCalls.get());
        assertEquals(db.statementsCreated.get(), db.statementsClosed.get());
        assertEquals(db.resultSetsCreated.get(), db.resultSetsClosed.get());
    }

    @Test
    void createRejectsFutureDateAndInvalidInitialWorkflowBeforeJdbc() {
        Fixture db = new Fixture();
        LostFoundReportService service = service(db);
        LostFoundReport future = report(null, 21, ReportType.FOUND, ReportStatus.FOUND,
                ModerationStatus.PENDING_REVIEW, null, null, null, LocalDate.now().plusDays(1));

        assertThrows(ValidationException.class, () -> service.create(future));
        assertThrows(ValidationException.class, () -> service.create(report(null, 21, ReportType.LOST,
                ReportStatus.FOUND, ModerationStatus.PENDING_REVIEW, null, null, null, EVENT_DATE)));
        assertTrue(db.sql.isEmpty());
    }

    @Test
    void retrieveByIdThrowsNotFoundWhenAbsent() {
        Fixture db = new Fixture();
        LostFoundReportService service = service(db);
        db.rows.put(71L, row(71, 5, "LOST", "LOST", "APPROVED", null, null, null, EVENT_DATE));

        assertEquals(71L, service.getById(71).id());
        assertThrows(EntityNotFoundException.class, () -> service.getById(999));
        assertTrue(db.sql.get(0).contains("FROM lost_found_reports WHERE id = ?"));
        assertEquals(999L, db.parameters.get(1).get(1));
    }

    @Test
    void reporterAndApprovedQueriesDelegateAndFilterThroughDao() {
        Fixture db = new Fixture();
        db.rows.put(1L, row(1, 5, "LOST", "LOST", "APPROVED", null, null, null, EVENT_DATE));
        db.rows.put(2L, row(2, 5, "FOUND", "FOUND", "PENDING_REVIEW", null, null, null, EVENT_DATE.plusDays(1)));
        db.rows.put(3L, row(3, 6, "LOST", "RECOVERED", "APPROVED", null, null, null, EVENT_DATE.plusDays(2)));
        LostFoundReportService service = service(db);

        assertEquals(2, service.findByReporterId(5).size());
        assertEquals(2, service.findApproved().size());
        assertEquals(5L, db.parameters.get(0).get(1));
        assertTrue(db.sql.get(0).contains("WHERE reporter_id = ?"));
        assertTrue(db.sql.get(1).contains("WHERE moderation_status = 'APPROVED'"));
    }

    @Test
    void statusUpdatesAllowDocumentedProgressionAndRejectInvalidTransitions() {
        Fixture db = new Fixture();
        db.rows.put(71L, row(71, 5, "LOST", "LOST", "APPROVED", null, null, null, EVENT_DATE));
        LostFoundReportService service = service(db);

        assertTrue(service.updateStatus(71, ReportStatus.LOST, ReportStatus.RECOVERED));
        assertTrue(service.updateStatus(71, ReportStatus.RECOVERED, ReportStatus.CLOSED));
        assertEquals("CLOSED", db.rows.get(71L).get("status"));
        assertFalse(service.updateStatus(71, ReportStatus.RECOVERED, ReportStatus.CLOSED));
        assertThrows(ConflictException.class,
                () -> service.updateStatus(71, ReportStatus.CLOSED, ReportStatus.LOST));
        assertThrows(ConflictException.class,
                () -> service.updateStatus(71, ReportStatus.LOST, ReportStatus.CLOSED));
    }

    @Test
    void moderationRequiresRejectionReasonAndUsesExistingDaoOperation() {
        Fixture db = new Fixture();
        db.rows.put(71L, row(71, 5, "FOUND", "FOUND", "PENDING_REVIEW", null, null, null, EVENT_DATE));
        LostFoundReportService service = service(db);

        assertThrows(ValidationException.class,
                () -> service.moderate(71, ModerationStatus.REJECTED, "  ", 9));
        assertTrue(db.sql.isEmpty());
        assertTrue(service.moderate(71, ModerationStatus.REJECTED, "Insufficient details", 9));
        assertEquals("REJECTED", db.rows.get(71L).get("moderation_status"));
        assertEquals("Insufficient details", db.rows.get(71L).get("moderation_reason"));
        assertEquals(9L, db.rows.get(71L).get("moderated_by"));
        assertFalse(service.moderate(71, ModerationStatus.APPROVED, null, 9));
        assertThrows(ValidationException.class,
                () -> service.moderate(71, ModerationStatus.PENDING_REVIEW, null, 9));
    }

    @Test
    void jdbcFailureRemainsDataAccessException() {
        Fixture db = new Fixture();
        db.failQueries = true;

        assertThrows(DataAccessException.class, () -> service(db).getById(71));
        assertEquals(1, db.connectionCloseCalls.get());
        assertEquals(1, db.statementsClosed.get());
        assertEquals(0, db.resultSetsClosed.get());
    }

    private static LostFoundReportService service(Fixture db) {
        return new LostFoundReportService(new LostFoundReportDao(new JdbcExecutor(db::openConnection)));
    }

    private static LostFoundReport report(Long id, long reporterId, ReportType type, ReportStatus status,
            ModerationStatus moderation, String reason, Long moderatedBy, LocalDateTime moderatedAt,
            LocalDate eventDate) {
        return new LostFoundReport(id, reporterId, type, "Milo", "DOG", "MIXED", "Friendly animal",
                "/media/milo.jpg", eventDate, "Tunis", "+21600000000", status, moderation, reason,
                moderatedBy, moderatedAt, id == null ? null : CREATED, id == null ? null : UPDATED);
    }

    private static LinkedHashMap<String, Object> row(long id, long reporterId, String type, String status,
            String moderationStatus, String moderationReason, Long moderatedBy, Timestamp moderatedAt,
            LocalDate eventDate) {
        LinkedHashMap<String, Object> values = new LinkedHashMap<>();
        values.put("id", id);
        values.put("reporter_id", reporterId);
        values.put("report_type", type);
        values.put("animal_name", "Milo");
        values.put("species_code", "DOG");
        values.put("breed_code", "MIXED");
        values.put("description", "Friendly animal");
        values.put("photo_path", "/media/milo.jpg");
        values.put("event_date", Date.valueOf(eventDate));
        values.put("location", "Tunis");
        values.put("contact_phone", "+21600000000");
        values.put("status", status);
        values.put("moderation_status", moderationStatus);
        values.put("moderation_reason", moderationReason);
        values.put("moderated_by", moderatedBy);
        values.put("moderated_at", moderatedAt);
        values.put("created_at", Timestamp.valueOf(CREATED));
        values.put("updated_at", Timestamp.valueOf(UPDATED));
        return values;
    }

    private static final class Fixture {
        private final Map<Long, LinkedHashMap<String, Object>> rows = new LinkedHashMap<>();
        private final List<String> sql = new ArrayList<>();
        private final List<Map<Integer, Object>> parameters = new ArrayList<>();
        private final AtomicBoolean connectionClosed = new AtomicBoolean();
        private final AtomicInteger connectionCloseCalls = new AtomicInteger();
        private final AtomicInteger statementsCreated = new AtomicInteger();
        private final AtomicInteger statementsClosed = new AtomicInteger();
        private final AtomicInteger resultSetsCreated = new AtomicInteger();
        private final AtomicInteger resultSetsClosed = new AtomicInteger();
        private final AtomicInteger commits = new AtomicInteger();
        private final AtomicInteger rollbacks = new AtomicInteger();
        private long nextId = 101;
        private long lastGeneratedId;
        private boolean autoCommit = true;
        private boolean failQueries;

        private Connection openConnection() {
            connectionClosed.set(false);
            return proxy(Connection.class, (proxy, method, args) -> switch (method.getName()) {
                case "prepareStatement" -> {
                    String query = (String) args[0];
                    sql.add(query);
                    statementsCreated.incrementAndGet();
                    yield preparedStatement(query);
                }
                case "createStatement" -> throw new AssertionError("PreparedStatement is required");
                case "getAutoCommit" -> autoCommit;
                case "setAutoCommit" -> { autoCommit = (boolean) args[0]; yield null; }
                case "commit" -> { commits.incrementAndGet(); yield null; }
                case "rollback" -> { rollbacks.incrementAndGet(); yield null; }
                case "close" -> { connectionClosed.set(true); connectionCloseCalls.incrementAndGet(); yield null; }
                default -> defaultValue(method.getReturnType());
            });
        }

        private PreparedStatement preparedStatement(String query) {
            Map<Integer, Object> bound = new LinkedHashMap<>();
            parameters.add(bound);
            return proxy(PreparedStatement.class, (proxy, method, args) -> switch (method.getName()) {
                case "setLong", "setString", "setDate" -> { bound.put((Integer) args[0], args[1]); yield null; }
                case "setNull" -> { bound.put((Integer) args[0], null); yield null; }
                case "executeQuery" -> {
                    if (failQueries) throw new SQLException("planned query failure");
                    yield resultSet(select(query, bound));
                }
                case "executeUpdate" -> update(query, bound);
                case "getGeneratedKeys" -> resultSet(List.of(generatedKeyRow()));
                case "close" -> { statementsClosed.incrementAndGet(); yield null; }
                default -> defaultValue(method.getReturnType());
            });
        }

        private List<LinkedHashMap<String, Object>> select(String query, Map<Integer, Object> bound) {
            List<LinkedHashMap<String, Object>> found = new ArrayList<>();
            if (query.contains("WHERE id = ?")) {
                LinkedHashMap<String, Object> row = rows.get(((Number) bound.get(1)).longValue());
                if (row != null) found.add(new LinkedHashMap<>(row));
            } else if (query.contains("WHERE reporter_id = ?")) {
                long reporterId = ((Number) bound.get(1)).longValue();
                rows.values().stream().filter(row -> ((Number) row.get("reporter_id")).longValue() == reporterId)
                        .forEach(row -> found.add(new LinkedHashMap<>(row)));
            } else if (query.contains("WHERE moderation_status = 'APPROVED'")) {
                rows.values().stream().filter(row -> "APPROVED".equals(row.get("moderation_status")))
                        .forEach(row -> found.add(new LinkedHashMap<>(row)));
            }
            return found;
        }

        private int update(String query, Map<Integer, Object> bound) throws SQLException {
            if (query.startsWith("INSERT INTO lost_found_reports")) {
                long id = nextId++;
                lastGeneratedId = id;
                rows.put(id, row(id, ((Number) bound.get(1)).longValue(), (String) bound.get(2),
                        (String) bound.get(11), "PENDING_REVIEW", null, null, null,
                        ((Date) bound.get(8)).toLocalDate()));
                rows.get(id).put("animal_name", bound.get(3));
                rows.get(id).put("species_code", bound.get(4));
                rows.get(id).put("breed_code", bound.get(5));
                rows.get(id).put("description", bound.get(6));
                rows.get(id).put("photo_path", bound.get(7));
                rows.get(id).put("location", bound.get(9));
                rows.get(id).put("contact_phone", bound.get(10));
                return 1;
            }
            if (query.startsWith("UPDATE lost_found_reports SET status")) {
                LinkedHashMap<String, Object> existing = rows.get(((Number) bound.get(2)).longValue());
                if (existing == null || !bound.get(3).equals(existing.get("status"))) return 0;
                existing.put("status", bound.get(1));
                return 1;
            }
            if (query.startsWith("UPDATE lost_found_reports\nSET moderation_status")) {
                LinkedHashMap<String, Object> existing = rows.get(((Number) bound.get(4)).longValue());
                if (existing == null || !"PENDING_REVIEW".equals(existing.get("moderation_status"))) return 0;
                existing.put("moderation_status", bound.get(1));
                existing.put("moderation_reason", bound.get(2));
                existing.put("moderated_by", bound.get(3));
                existing.put("moderated_at", Timestamp.valueOf(LocalDateTime.now()));
                return 1;
            }
            throw new SQLException("Unexpected update in fixture");
        }

        private LinkedHashMap<String, Object> generatedKeyRow() {
            LinkedHashMap<String, Object> key = new LinkedHashMap<>();
            key.put("id", lastGeneratedId);
            return key;
        }

        private ResultSet resultSet(List<LinkedHashMap<String, Object>> selectedRows) {
            resultSetsCreated.incrementAndGet();
            AtomicInteger cursor = new AtomicInteger(-1);
            AtomicBoolean lastWasNull = new AtomicBoolean();
            return proxy(ResultSet.class, (proxy, method, args) -> switch (method.getName()) {
                case "next" -> cursor.incrementAndGet() < selectedRows.size();
                case "getLong", "getInt", "getString", "getTimestamp", "getDate" -> {
                    LinkedHashMap<String, Object> row = selectedRows.get(cursor.get());
                    Object value = args[0] instanceof Integer column
                            ? new ArrayList<>(row.values()).get(column - 1)
                            : row.get((String) args[0]);
                    lastWasNull.set(value == null);
                    if (method.getName().equals("getLong")) yield value == null ? 0L : ((Number) value).longValue();
                    if (method.getName().equals("getInt")) yield value == null ? 0 : ((Number) value).intValue();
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
