package com.pawcare.api;

import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ApiException;
import com.pawcare.exception.TransactionException;
import com.pawcare.model.ReportStatus;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.UserRole;
import com.pawcare.service.CatalogXmlService;
import com.pawcare.service.MediaStorageService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.nio.file.Files;
import java.io.IOException;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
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

/** REST API proxy tests; no MySQL connection is used. */
class LostFoundResourceTest {
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 3, 4, 5, 6, 7);

    @TempDir
    Path tempDir;

    @Test
    void publicListUsesApprovedReportQuery() {
        FakeDb db = new FakeDb();

        assertTrue(resource(db).listApproved().isEmpty());

        assertTrue(db.sql.get(0).contains("moderation_status = 'APPROVED'"));
    }

    @Test
    void reporterCanUpdateOnlyTheirOwnDocumentedStatusProgression() {
        FakeDb db = new FakeDb();
        db.rows.put(71L, row(71, 8, ReportStatus.LOST));
        LostFoundResource resource = resource(db);

        ApiException forbidden = assertThrows(ApiException.class, () -> resource.updateStatus(
                request(9, UserRole.OWNER), 71, new LostFoundResource.StatusRequest("RECOVERED")));
        assertEquals(403, forbidden.getStatus());
        assertTrue(db.sql.stream().noneMatch(sql -> sql.startsWith("UPDATE lost_found_reports")));

        var updated = resource.updateStatus(request(8, UserRole.OWNER), 71,
                new LostFoundResource.StatusRequest("RECOVERED"));
        assertEquals("RECOVERED", updated.status());
        assertTrue(db.sql.stream().anyMatch(sql -> sql.startsWith("UPDATE lost_found_reports")));
    }

    @Test
    void onlyAdminCanModerateReports() {
        FakeDb db = new FakeDb();
        ApiException forbidden = assertThrows(ApiException.class, () -> resource(db).moderate(
                request(8, UserRole.OWNER), 71, new LostFoundResource.ModerationRequest("APPROVED", null)));

        assertEquals(403, forbidden.getStatus());
        assertTrue(db.sql.isEmpty());
    }

    @Test
    void pendingReportDetailsRemainHiddenFromPublicAndOtherUsers() {
        FakeDb db = new FakeDb();
        db.rows.put(71L, row(71, 8, ReportStatus.LOST));
        LostFoundResource resource = resource(db);

        ApiException anonymous = assertThrows(ApiException.class, () -> resource.getReport(requestWithoutIdentity(), 71));
        ApiException otherOwner = assertThrows(ApiException.class,
                () -> resource.getReport(request(9, UserRole.OWNER), 71));

        assertEquals(404, anonymous.getStatus());
        assertEquals(404, otherOwner.getStatus());
    }

    @Test
    void createRejectsInvalidCatalogPairBeforeStoringPhotoOrWriting() {
        FakeDb db = new FakeDb();
        LostFoundResource resource = resource(db);

        ApiException invalid = assertThrows(ApiException.class, () -> resource.create(
                request(8, UserRole.OWNER), "LOST", "Milo", "DOG", "UNKNOWN_BREED", "Description",
                "2026-03-04", "Tunis", "+21600000000", null, null));

        assertEquals(400, invalid.getStatus());
        assertTrue(db.sql.isEmpty());
    }

    @Test
    void reporterOnlyDtoDoesNotAcceptReporterOrModerationFields() {
        assertEquals(List.of("status"), java.util.Arrays.stream(LostFoundResource.StatusRequest.class
                .getRecordComponents()).map(java.lang.reflect.RecordComponent::getName).toList());
        assertEquals(List.of("decision", "reason"), java.util.Arrays.stream(LostFoundResource.ModerationRequest.class
                .getRecordComponents()).map(java.lang.reflect.RecordComponent::getName).toList());
    }

    @Test
    void uploadedPhotoIsPreservedWhenCommitSucceededButResponseFailed() throws IOException {
        assertPhotoPreservedForOutcome(TransactionException.Outcome.COMMITTED);
    }

    @Test
    void uploadedPhotoIsPreservedWhenCommitOutcomeIsUnknown() throws IOException {
        assertPhotoPreservedForOutcome(TransactionException.Outcome.UNKNOWN);
    }

    @Test
    void uploadedPhotoIsDeletedWhenRollbackIsConfirmed() throws IOException {
        String filename = "rollback-photo.jpg";
        Path photo = tempDir.resolve(filename);
        Files.writeString(photo, "image bytes");

        resource(new FakeDb(), tempDir).cleanupPhotoAfterFailure(filename,
                new TransactionException("Transaction failed", new RuntimeException("database failure"),
                        TransactionException.Outcome.NOT_COMMITTED));

        assertFalse(Files.exists(photo));
    }

    private void assertPhotoPreservedForOutcome(TransactionException.Outcome outcome) throws IOException {
        String filename = outcome.name().toLowerCase() + "-photo.jpg";
        Path photo = tempDir.resolve(filename);
        Files.writeString(photo, "image bytes");

        resource(new FakeDb(), tempDir).cleanupPhotoAfterFailure(filename,
                new TransactionException("Transaction result uncertain", new RuntimeException("connection failure"), outcome));

        assertTrue(Files.exists(photo));
    }

    private static LostFoundResource resource(FakeDb db) {
        return resource(db, Path.of("target", "test-media"));
    }

    private static LostFoundResource resource(FakeDb db, Path storageDirectory) {
        return new LostFoundResource(new JdbcExecutor(db::connection), new CatalogXmlService(),
                new MediaStorageService(storageDirectory));
    }

    private static HttpServletRequest request(long id, UserRole role) {
        return proxy(HttpServletRequest.class, (method, args) -> {
            if (method.equals("getAttribute") && AuthFilter.AUTHENTICATED_USER_ATTR.equals(args[0]))
                return new AuthenticatedUser(id, role);
            return defaultValue(returnType(method));
        });
    }

    private static HttpServletRequest requestWithoutIdentity() {
        return proxy(HttpServletRequest.class, (method, args) -> defaultValue(returnType(method)));
    }

    private static LinkedHashMap<String, Object> row(long id, long reporterId, ReportStatus status) {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("id", id); row.put("reporter_id", reporterId); row.put("report_type", "LOST");
        row.put("animal_name", "Milo"); row.put("species_code", "DOG"); row.put("breed_code", "LABRADOR");
        row.put("description", "Description"); row.put("photo_path", null);
        row.put("event_date", Date.valueOf(LocalDate.of(2026, 3, 1))); row.put("location", "Tunis");
        row.put("contact_phone", "+21600000000"); row.put("status", status.name());
        row.put("moderation_status", "PENDING_REVIEW"); row.put("moderation_reason", null);
        row.put("moderated_by", null); row.put("moderated_at", null);
        row.put("created_at", Timestamp.valueOf(CREATED)); row.put("updated_at", Timestamp.valueOf(CREATED));
        return row;
    }

    private static final class FakeDb {
        final Map<Long, LinkedHashMap<String, Object>> rows = new LinkedHashMap<>();
        final List<String> sql = new ArrayList<>();

        Connection connection() {
            return proxy(Connection.class, (method, args) -> {
                if (method.equals("prepareStatement")) {
                    String query = (String) args[0]; sql.add(query); Map<Integer, Object> values = new LinkedHashMap<>();
                    return proxy(PreparedStatement.class, (statementMethod, statementArgs) -> {
                        if (statementMethod.startsWith("set")) { values.put((Integer) statementArgs[0], statementArgs[1]); return null; }
                        if (statementMethod.equals("executeQuery")) return resultSet(query, values);
                        if (statementMethod.equals("executeUpdate")) return update(query, values);
                        return defaultValue(returnType(statementMethod));
                    });
                }
                return defaultValue(returnType(method));
            });
        }

        int update(String query, Map<Integer, Object> values) {
            if (!query.startsWith("UPDATE lost_found_reports SET status")) return 0;
            var row = rows.get(((Number) values.get(2)).longValue());
            if (row == null || !row.get("status").equals(values.get(3))) return 0;
            row.put("status", values.get(1)); return 1;
        }

        ResultSet resultSet(String query, Map<Integer, Object> values) {
            List<LinkedHashMap<String, Object>> selected = new ArrayList<>();
            if (query.contains("FROM lost_found_reports WHERE id = ?")) {
                var row = rows.get(((Number) values.get(1)).longValue());
                if (row != null) selected.add(new LinkedHashMap<>(row));
            }
            AtomicInteger cursor = new AtomicInteger(-1); AtomicBoolean wasNull = new AtomicBoolean();
            return proxy(ResultSet.class, (method, args) -> {
                if (method.equals("next")) return cursor.incrementAndGet() < selected.size();
                if (method.equals("wasNull")) return wasNull.get();
                if (method.equals("close")) return null;
                if (method.startsWith("get")) {
                    LinkedHashMap<String, Object> current = selected.get(cursor.get());
                    Object value = args[0] instanceof Integer col
                            ? new ArrayList<>(current.values()).get(col - 1) : current.get((String) args[0]);
                    wasNull.set(value == null);
                    return switch (method) {
                        case "getLong" -> value == null ? 0L : ((Number) value).longValue();
                        case "getInt" -> value == null ? 0 : ((Number) value).intValue();
                        default -> value;
                    };
                }
                return defaultValue(returnType(method));
            });
        }
    }

    @FunctionalInterface private interface Invocation { Object invoke(String method, Object[] args) throws Throwable; }
    @SuppressWarnings("unchecked") private static <T> T proxy(Class<T> type, Invocation invocation) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> invocation.invoke(method.getName(), args == null ? new Object[0] : args));
    }
    private static Class<?> returnType(java.lang.reflect.Method method) { return returnType(method.getName()); }
    private static Class<?> returnType(String method) {
        return switch (method) { case "next", "wasNull", "getBoolean", "getAutoCommit" -> boolean.class;
            case "getLong" -> long.class; case "getInt", "executeUpdate" -> int.class; default -> Object.class; };
    }
    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false; if (type == long.class) return 0L; if (type == int.class) return 0;
        return null;
    }
}
