package com.pawcare.dao;

import com.pawcare.exception.DataAccessException;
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

import static org.junit.jupiter.api.Assertions.*;

/** JDBC proxy unit tests: these verify DAO behavior, not execution against MySQL. */
class LostFoundReportDaoTest {
    private static final LocalDate EVENT_DATE = LocalDate.of(2026, 5, 7);
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 5, 8, 9, 10, 11);
    private static final LocalDateTime UPDATED = LocalDateTime.of(2026, 5, 9, 10, 11, 12);
    private static final LocalDateTime MODERATED = LocalDateTime.of(2026, 5, 10, 11, 12, 13);

    @Test
    void findByIdMapsAllFieldsEnumsAndTimestamps() {
        FakeDb db = new FakeDb();
        db.rows.put(71L, row(71, 14, "Milo", "DOG", "MIXED", "Brown dog, red collar", "/photos/1.jpg",
                EVENT_DATE, "Tunis", "+2165550101", "LOST", "APPROVED", null, 90L, MODERATED, CREATED, UPDATED));

        LostFoundReport found = dao(db).findById(71).orElseThrow();

        assertEquals(new LostFoundReport(71L, 14L, ReportType.LOST, "Milo", "DOG", "MIXED",
                "Brown dog, red collar", "/photos/1.jpg", EVENT_DATE, "Tunis", "+2165550101",
                ReportStatus.LOST, ModerationStatus.APPROVED, null, 90L, MODERATED, CREATED, UPDATED), found);
        assertEquals(71L, db.parameters.get(0).get(1));
        assertTrue(db.allPrepared);
    }

    @Test
    void nullableAnimalNamePhotoAndModerationFieldsMapCorrectly() {
        FakeDb db = new FakeDb();
        db.rows.put(72L, row(72, 14, null, "CAT", "UNKNOWN", "Found near the park", null,
                EVENT_DATE, "Sfax", "+2165550102", "FOUND", "PENDING_REVIEW", null, null, null, CREATED, UPDATED));

        LostFoundReport found = dao(db).findById(72).orElseThrow();

        assertEquals(ReportType.FOUND, found.reportType());
        assertNull(found.animalName());
        assertNull(found.photoPath());
        assertNull(found.moderationReason());
        assertNull(found.moderatedBy());
        assertNull(found.moderatedAt());
    }

    @Test
    void findByReporterAndApprovedLookupFilterCorrectRows() {
        FakeDb db = new FakeDb();
        db.rows.put(1L, row(1, 14, null, "DOG", "X", "A", null, EVENT_DATE, "Tunis", "123",
                "LOST", "APPROVED", null, null, null, CREATED, UPDATED));
        db.rows.put(2L, row(2, 14, null, "CAT", "Y", "B", null, EVENT_DATE, "Sfax", "234",
                "FOUND", "PENDING_REVIEW", null, null, null, CREATED.plusDays(1), UPDATED));
        db.rows.put(3L, row(3, 15, null, "DOG", "X", "C", null, EVENT_DATE, "Tunis", "345",
                "RECOVERED", "APPROVED", null, null, null, CREATED.plusDays(2), UPDATED));
        LostFoundReportDao dao = dao(db);

        assertEquals(2, dao.findByReporterId(14).size());
        assertEquals(14L, db.parameters.get(0).get(1));
        List<LostFoundReport> approved = dao.findApproved();
        assertEquals(2, approved.size());
        assertTrue(approved.stream().allMatch(report -> report.moderationStatus() == ModerationStatus.APPROVED));
        assertTrue(db.sql.get(0).contains("WHERE reporter_id = ?"));
        assertTrue(db.sql.get(1).contains("moderation_status = 'APPROVED'"));
    }

    @Test
    void findByIdReturnsEmptyWhenMissing() {
        assertTrue(dao(new FakeDb()).findById(900).isEmpty());
    }

    @Test
    void createReturnsGeneratedIdAndDatabaseManagedValues() {
        FakeDb db = new FakeDb();
        LostFoundReport input = new LostFoundReport(null, 14L, ReportType.FOUND, null, "CAT", "UNKNOWN",
                "Found near the park", null, EVENT_DATE, "Sfax", "+2165550102", ReportStatus.FOUND,
                ModerationStatus.PENDING_REVIEW, null, null, null, null, null);

        LostFoundReport created = dao(db).create(input);

        assertEquals(101L, created.id());
        assertEquals(14L, created.reporterId());
        assertEquals(ReportType.FOUND, created.reportType());
        assertNull(created.animalName());
        assertEquals(EVENT_DATE, created.eventDate());
        assertEquals(ReportStatus.FOUND, created.status());
        assertEquals(ModerationStatus.PENDING_REVIEW, created.moderationStatus());
        assertEquals(CREATED, created.createdAt());
        assertEquals(UPDATED, created.updatedAt());
        assertEquals(14L, db.parameters.get(0).get(1));
        assertEquals("FOUND", db.parameters.get(0).get(2));
        assertNull(db.parameters.get(0).get(3));
        assertEquals(Date.valueOf(EVENT_DATE), db.parameters.get(0).get(8));
        assertEquals("FOUND", db.parameters.get(0).get(11));
        assertTrue(db.sql.get(0).startsWith("INSERT INTO lost_found_reports"));
        assertEquals(1, db.commits);
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementsClosed.get());
        assertTrue(db.resultSetsClosed.get());
    }

    @Test
    void updateStatusUsesExpectedStatusForCompareAndSet() {
        FakeDb db = new FakeDb();
        db.rows.put(71L, row(71, 14, "Milo", "DOG", "MIXED", "Details", null, EVENT_DATE,
                "Tunis", "+2165550101", "LOST", "APPROVED", null, null, null, CREATED, UPDATED));
        LostFoundReportDao dao = dao(db);

        assertTrue(dao.updateStatus(71, ReportStatus.LOST, ReportStatus.RECOVERED));
        assertEquals("RECOVERED", db.rows.get(71L).get("status"));
        assertEquals("RECOVERED", db.parameters.get(0).get(1));
        assertEquals(71L, db.parameters.get(0).get(2));
        assertEquals("LOST", db.parameters.get(0).get(3));
        assertTrue(db.sql.get(0).contains("WHERE id = ? AND status = ?"));
        assertFalse(dao.updateStatus(71, ReportStatus.LOST, ReportStatus.CLOSED));
    }

    @Test
    void moderationTargetsOnlyPendingReviewAndPersistsModeratorMetadata() {
        FakeDb db = new FakeDb();
        db.rows.put(71L, row(71, 14, "Milo", "DOG", "MIXED", "Details", null, EVENT_DATE,
                "Tunis", "+2165550101", "LOST", "PENDING_REVIEW", null, null, null, CREATED, UPDATED));
        LostFoundReportDao dao = dao(db);

        assertTrue(dao.moderate(71, ModerationStatus.REJECTED, "Insufficient details", 90));
        assertEquals("REJECTED", db.rows.get(71L).get("moderation_status"));
        assertEquals("Insufficient details", db.rows.get(71L).get("moderation_reason"));
        assertEquals(90L, db.rows.get(71L).get("moderated_by"));
        assertEquals(Timestamp.valueOf(MODERATED), db.rows.get(71L).get("moderated_at"));
        assertTrue(db.sql.get(0).contains("moderation_status = 'PENDING_REVIEW'"));
        assertFalse(dao.moderate(71, ModerationStatus.APPROVED, null, 90));
        assertThrows(IllegalArgumentException.class,
                () -> dao.moderate(71, ModerationStatus.PENDING_REVIEW, null, 90));
    }

    @Test
    void jdbcErrorsAreWrappedAndResourcesClosed() {
        FakeDb db = new FakeDb();
        db.failQueries = true;

        DataAccessException error = assertThrows(DataAccessException.class, () -> dao(db).findById(71));

        assertEquals("Échec d'une requête JDBC.", error.getMessage());
        assertInstanceOf(SQLException.class, error.getCause());
        assertFalse(error.getMessage().contains("+2165550101"));
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementsClosed.get());
        assertTrue(db.resultSetsClosed.get());
    }

    @Test
    void createRejectsPersistedOrInvalidInitialStates() {
        FakeDb db = new FakeDb();
        LostFoundReportDao dao = dao(db);
        assertThrows(IllegalArgumentException.class, () -> dao.create(new LostFoundReport(1L, 14L,
                ReportType.LOST, null, "DOG", "X", "Details", null, EVENT_DATE, "Tunis", "123",
                ReportStatus.LOST, ModerationStatus.PENDING_REVIEW, null, null, null, CREATED, UPDATED)));
        assertThrows(IllegalArgumentException.class, () -> dao.create(new LostFoundReport(null, 14L,
                ReportType.LOST, null, "DOG", "X", "Details", null, EVENT_DATE, "Tunis", "123",
                ReportStatus.CLOSED, ModerationStatus.PENDING_REVIEW, null, null, null, null, null)));
        assertTrue(db.sql.isEmpty());
    }

    private static LostFoundReportDao dao(FakeDb db) {
        return new LostFoundReportDao(new JdbcExecutor(db::connection));
    }

    private static LinkedHashMap<String, Object> row(long id, long reporterId, String animalName,
            String speciesCode, String breedCode, String description, String photoPath, LocalDate eventDate,
            String location, String phone, String status, String moderationStatus, String moderationReason,
            Long moderatedBy, LocalDateTime moderatedAt, LocalDateTime createdAt, LocalDateTime updatedAt) {
        LinkedHashMap<String, Object> values = new LinkedHashMap<>();
        values.put("id", id);
        values.put("reporter_id", reporterId);
        values.put("report_type", status.equals("FOUND") ? "FOUND" : "LOST");
        values.put("animal_name", animalName);
        values.put("species_code", speciesCode);
        values.put("breed_code", breedCode);
        values.put("description", description);
        values.put("photo_path", photoPath);
        values.put("event_date", Date.valueOf(eventDate));
        values.put("location", location);
        values.put("contact_phone", phone);
        values.put("status", status);
        values.put("moderation_status", moderationStatus);
        values.put("moderation_reason", moderationReason);
        values.put("moderated_by", moderatedBy);
        values.put("moderated_at", moderatedAt == null ? null : Timestamp.valueOf(moderatedAt));
        values.put("created_at", Timestamp.valueOf(createdAt));
        values.put("updated_at", Timestamp.valueOf(updatedAt));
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
            if (query.startsWith("INSERT INTO lost_found_reports")) {
                long id = nextId++;
                String reportType = (String) p.get(2);
                rows.put(id, row(id, ((Number) p.get(1)).longValue(), (String) p.get(3), (String) p.get(4),
                        (String) p.get(5), (String) p.get(6), (String) p.get(7), ((Date) p.get(8)).toLocalDate(),
                        (String) p.get(9), (String) p.get(10), (String) p.get(11), "PENDING_REVIEW",
                        null, null, null, CREATED, UPDATED));
                rows.get(id).put("report_type", reportType);
                return 1;
            }
            if (query.contains("SET status = ?")) {
                LinkedHashMap<String, Object> value = rows.get(((Number) p.get(2)).longValue());
                if (value == null || !p.get(3).equals(value.get("status"))) return 0;
                value.put("status", p.get(1));
                return 1;
            }
            if (query.contains("SET moderation_status = ?")) {
                LinkedHashMap<String, Object> value = rows.get(((Number) p.get(4)).longValue());
                if (value == null || !"PENDING_REVIEW".equals(value.get("moderation_status"))) return 0;
                value.put("moderation_status", p.get(1)); value.put("moderation_reason", p.get(2));
                value.put("moderated_by", p.get(3)); value.put("moderated_at", Timestamp.valueOf(MODERATED));
                return 1;
            }
            throw new AssertionError("Unexpected update SQL: " + query);
        }

        private List<Map<String, Object>> select(String query, Map<Integer, Object> p) {
            if (query.contains("FROM lost_found_reports WHERE id = ?")) {
                Map<String, Object> match = rows.get(((Number) p.get(1)).longValue());
                return match == null ? List.of() : List.of(match);
            }
            if (query.contains("WHERE reporter_id = ?")) {
                long wanted = ((Number) p.get(1)).longValue();
                return rows.values().stream()
                        .filter(value -> ((Number) value.get("reporter_id")).longValue() == wanted)
                        .map(value -> (Map<String, Object>) value).toList();
            }
            if (query.contains("WHERE moderation_status = 'APPROVED'")) {
                return rows.values().stream()
                        .filter(value -> "APPROVED".equals(value.get("moderation_status")))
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
                case "getString", "getTimestamp", "getDate" -> {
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
