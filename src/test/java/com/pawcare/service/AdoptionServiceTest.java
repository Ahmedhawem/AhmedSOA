package com.pawcare.service;

import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ApiException;
import com.pawcare.exception.ConflictException;
import com.pawcare.model.AdoptionRequest;
import com.pawcare.model.Sex;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** JDBC proxy tests for the adoption transfer transaction; no live MySQL is used. */
class AdoptionServiceTest {
    @Test
    void transferUsesOneConnectionAndCommitsAllWritesAfterLocksAndValidation() {
        FakeDb db = new FakeDb();
        AdoptionRequest result = service(db).acceptRequest(4, 5, 3, "Welcome");

        assertEquals("ACCEPTED", result.status().name());
        assertEquals(1, db.commits);
        assertEquals(0, db.rollbacks);
        assertEquals(List.of("listing-lock", "request-lock", "animal-lock", "accepted-appointments-check",
                "cancel-pending-appointments", "transfer-owner", "accept-request", "reject-other-requests",
                "mark-listing-adopted", "request-readback"), db.events);
        assertTrue(db.connectionsUsed.stream().allMatch(connection -> connection == db.connection));
        assertEquals(1, db.connectionCloses);
    }

    @Test
    void ownerCannotAcceptRequestForAnotherPublishersListing() {
        FakeDb db = new FakeDb();
        db.listing.put("publisher_id", 77L);

        ApiException error = assertThrows(ApiException.class, () -> service(db).acceptRequest(4, 5, 3, null));

        assertEquals(403, error.getStatus());
        assertEquals(0, db.commits);
        assertEquals(1, db.rollbacks);
        assertFalse(db.events.contains("transfer-owner"));
    }

    @Test
    void rejectsNonPendingRequestAndRollsBackWithoutTransfer() {
        FakeDb db = new FakeDb();
        db.request.put("status", "REJECTED");

        assertThrows(ConflictException.class, () -> service(db).acceptRequest(4, 5, 3, null));

        assertEquals(0, db.commits);
        assertEquals(1, db.rollbacks);
        assertFalse(db.events.contains("transfer-owner"));
    }

    @Test
    void acceptedFutureAppointmentPreventsTransfer() {
        FakeDb db = new FakeDb();
        db.futureAccepted = true;

        assertThrows(ConflictException.class, () -> service(db).acceptRequest(4, 5, 3, null));

        assertEquals(0, db.commits);
        assertEquals(1, db.rollbacks);
        assertFalse(db.events.contains("cancel-pending-appointments"));
        assertFalse(db.events.contains("transfer-owner"));
    }

    @Test
    void applicantCannotCancelAnotherUsersPendingRequest() {
        FakeDb db = new FakeDb();

        ApiException error = assertThrows(ApiException.class, () -> service(db).cancelRequest(5, 8));

        assertEquals(403, error.getStatus());
        assertEquals(0, db.commits);
        assertEquals(1, db.rollbacks);
        assertFalse(db.events.contains("cancel-pending-appointments"));
    }

    @Test
    void applicantCanCancelTheirPendingRequest() {
        FakeDb db = new FakeDb();

        AdoptionRequest cancelled = service(db).cancelRequest(5, 9);

        assertEquals("CANCELLED", cancelled.status().name());
        assertEquals(1, db.commits);
        assertEquals(0, db.rollbacks);
        assertTrue(db.events.contains("cancel-request"));
    }

    @Test
    void listingOwnerCanRejectTheirPendingRequest() {
        FakeDb db = new FakeDb();

        AdoptionRequest rejected = service(db).rejectRequest(4, 5, 3, "Not suitable");

        assertEquals("REJECTED", rejected.status().name());
        assertEquals(1, db.commits);
        assertEquals(0, db.rollbacks);
        assertTrue(db.events.contains("reject-request"));
    }

    @Test
    void linkedAnimalListingUpdateUsesDatabaseDetailsWhenRedundantFieldsAreAbsent() {
        FakeDb db = new FakeDb();

        var updated = service(db).updateListing(4, 3, "New title", null, null, null,
                null, null, "Updated description", "Tunis");

        assertEquals("Milo", updated.animalName());
        assertEquals("DOG", updated.speciesCode());
        assertEquals("MIXED", updated.breedCode());
        assertEquals(1, db.commits);
        assertEquals(0, db.rollbacks);
        assertTrue(db.events.contains("animal-lock"));
    }

    @Test
    void photoReplacementReturnsOldPathOnlyAfterTransactionCommits() {
        FakeDb db = new FakeDb();

        String oldPath = service(db).updateListingPhoto(4, 3, "replacement.jpg");

        assertEquals("old-photo.jpg", oldPath);
        assertEquals("replacement.jpg", db.listing.get("photo_path"));
        assertEquals(1, db.commits);
        assertEquals(0, db.rollbacks);
    }

    @Test
    void listingWithoutAnimalCreatesAnimalAndInitialMedicalRecordInTransferTransaction() {
        FakeDb db = new FakeDb();
        db.listing.put("animal_id", null);

        AdoptionRequest result = service(db).acceptRequest(4, 5, 3, null);

        assertEquals("ACCEPTED", result.status().name());
        assertTrue(db.events.contains("create-adopted-animal"));
        assertTrue(db.events.contains("create-initial-medical-record"));
        assertTrue(db.events.indexOf("create-adopted-animal") < db.events.indexOf("create-initial-medical-record"));
        assertTrue(db.events.indexOf("create-initial-medical-record") < db.events.indexOf("mark-listing-adopted"));
        assertEquals(1, db.commits);
        assertEquals(0, db.rollbacks);
    }

    @Test
    void listingUpdateFailureRollsBackEarlierTransferWrites() {
        FakeDb db = new FakeDb();
        db.failListingUpdate = true;

        assertThrows(RuntimeException.class, () -> service(db).acceptRequest(4, 5, 3, null));

        assertEquals(0, db.commits);
        assertEquals(1, db.rollbacks);
        assertTrue(db.events.contains("transfer-owner"));
        assertTrue(db.events.contains("accept-request"));
        assertTrue(db.events.contains("reject-other-requests"));
        assertTrue(db.events.contains("mark-listing-adopted"));
    }

    private static AdoptionService service(FakeDb db) {
        return new AdoptionService(new JdbcExecutor(db::open), CatalogXmlService.getDefaultInstance());
    }

    private static final class FakeDb {
        final Connection connection = proxy(Connection.class, this::connectionCall);
        final List<String> events = new ArrayList<>();
        final List<Connection> connectionsUsed = new ArrayList<>();
        final Map<String, Object> listing = new LinkedHashMap<>();
        final Map<String, Object> request = new LinkedHashMap<>();
        final Map<String, Object> animal = new LinkedHashMap<>();
        final Map<String, Object> medicalRecord = new LinkedHashMap<>();
        int commits;
        int rollbacks;
        int connectionCloses;
        boolean futureAccepted;
        boolean failListingUpdate;
        String requestStatus = "PENDING";

        FakeDb() {
            Timestamp stamp = Timestamp.valueOf("2026-02-03 10:11:12");
            listing.put("id", 4L);
            listing.put("publisher_id", 3L);
            listing.put("animal_id", 7L);
            listing.put("title", "Home needed");
            listing.put("animal_name", "Milo");
            listing.put("species_code", "DOG");
            listing.put("breed_code", "MIXED");
            listing.put("sex", "UNKNOWN");
            listing.put("description", "Friendly");
            listing.put("city", "Tunis");
            listing.put("photo_path", "old-photo.jpg");
            listing.put("adoption_status", "AVAILABLE");
            listing.put("moderation_status", "APPROVED");
            listing.put("created_at", stamp);
            listing.put("updated_at", stamp);
            request.putAll(Map.of("id", 5L, "listing_id", 4L, "requester_id", 9L,
                    "motivation_message", "I can care for Milo", "status", "PENDING",
                    "created_at", stamp, "updated_at", stamp));
            animal.putAll(Map.of("id", 7L, "owner_id", 3L, "name", "Milo", "species_code", "DOG",
                    "breed_code", "MIXED", "sex", "UNKNOWN", "active", true, "created_at", stamp));
            medicalRecord.put("id", 31L);
            medicalRecord.put("animal_id", 11L);
            medicalRecord.put("updated_at", stamp);
        }

        Connection open() { return connection; }

        Object connectionCall(String method, Object[] args) {
            return switch (method) {
                case "getAutoCommit" -> true;
                case "prepareStatement" -> {
                    connectionsUsed.add(connection);
                    String sql = (String) args[0];
                    Map<Integer, Object> values = new LinkedHashMap<>();
                    yield proxy(PreparedStatement.class, (name, parameters) -> statementCall(sql, values, name, parameters));
                }
                case "commit" -> { commits++; yield null; }
                case "rollback" -> { rollbacks++; yield null; }
                case "close" -> { connectionCloses++; yield null; }
                default -> defaultValue(method);
            };
        }

        Object statementCall(String sql, Map<Integer, Object> values, String method, Object[] args) throws SQLException {
            if (method.startsWith("set")) { values.put((Integer) args[0], args[1]); return null; }
            if (method.equals("executeQuery")) {
                if (sql.contains("FROM adoption_listings WHERE id = ? FOR UPDATE")) {
                    events.add("listing-lock"); return resultSet(List.of(listing));
                }
                if (sql.contains("FROM adoption_listings WHERE id = ?")) return resultSet(List.of(listing));
                if (sql.contains("FROM adoption_requests WHERE id = ? FOR UPDATE")) {
                    events.add("request-lock"); return resultSet(List.of(request));
                }
                if (sql.contains("FROM animals WHERE id = ? FOR UPDATE")) {
                    events.add("animal-lock"); return resultSet(List.of(animal));
                }
                if (sql.contains("FROM animals WHERE id = ?")) {
                    Map<String, Object> createdAnimal = new LinkedHashMap<>(animal);
                    createdAnimal.put("id", 11L);
                    createdAnimal.put("owner_id", 9L);
                    return resultSet(List.of(createdAnimal));
                }
                if (sql.contains("FROM medical_records WHERE id = ?")) return resultSet(List.of(medicalRecord));
                if (sql.contains("FROM appointments") && sql.contains("status = 'ACCEPTED'")) {
                    events.add("accepted-appointments-check");
                    return resultSet(futureAccepted ? List.of(Map.of("id", 1L)) : List.of());
                }
                if (sql.contains("FROM adoption_requests WHERE id = ?")) {
                    events.add("request-readback");
                    request.put("status", requestStatus);
                    request.put("response_note", "Welcome");
                    return resultSet(List.of(request));
                }
                return resultSet(List.of());
            }
            if (method.equals("executeUpdate")) {
                if (sql.startsWith("INSERT INTO animals")) { events.add("create-adopted-animal"); return 1; }
                if (sql.startsWith("INSERT INTO medical_records")) { events.add("create-initial-medical-record"); return 1; }
                if (sql.contains("UPDATE appointments SET status = 'CANCELLED'")) events.add("cancel-pending-appointments");
                else if (sql.startsWith("UPDATE adoption_listings SET photo_path =")) {
                    events.add("replace-photo");
                    listing.put("photo_path", values.get(1));
                    listing.put("moderation_status", "PENDING_REVIEW");
                }
                else if (sql.startsWith("UPDATE adoption_listings") && sql.contains("SET title =")) {
                    events.add("update-listing-content");
                    listing.put("title", values.get(1));
                    listing.put("animal_name", values.get(2));
                    listing.put("species_code", values.get(3));
                    listing.put("breed_code", values.get(4));
                    listing.put("age_months", values.get(5));
                    listing.put("sex", values.get(6));
                    listing.put("description", values.get(7));
                    listing.put("city", values.get(8));
                    listing.put("moderation_status", "PENDING_REVIEW");
                }
                else if (sql.startsWith("UPDATE animals SET owner_id")) events.add("transfer-owner");
                else if (sql.contains("SET status = 'ACCEPTED'")) { events.add("accept-request"); requestStatus = "ACCEPTED"; }
                else if (sql.contains("SET status = 'CANCELLED'")) { events.add("cancel-request"); requestStatus = "CANCELLED"; }
                else if (sql.contains("SET status = 'REJECTED'") && sql.contains("WHERE id = ?")) {
                    events.add("reject-request"); requestStatus = "REJECTED";
                }
                else if (sql.contains("SET status = 'REJECTED'")) events.add("reject-other-requests");
                else if (sql.contains("SET animal_id = ?, adoption_status = 'ADOPTED'")) {
                    events.add("mark-listing-adopted");
                    if (failListingUpdate) throw new SQLException("synthetic SQL failure");
                }
                return 1;
            }
            if (method.equals("getGeneratedKeys")) {
                if (sql.startsWith("INSERT INTO animals")) return resultSet(List.of(Map.of("id", 11L)));
                if (sql.startsWith("INSERT INTO medical_records")) return resultSet(List.of(Map.of("id", 31L)));
                return resultSet(List.of());
            }
            if (method.equals("close")) return null;
            return defaultValue(method);
        }

        private static ResultSet resultSet(List<Map<String, Object>> rows) {
            int[] index = {-1};
            Object[] last = {null};
            return proxy(ResultSet.class, (method, args) -> {
                if (method.equals("next")) { index[0]++; return index[0] < rows.size(); }
                if (method.equals("wasNull")) return last[0] == null;
                if (method.equals("close")) return null;
                if (method.startsWith("get") && args != null && args.length == 1
                        && (args[0] instanceof String || args[0] instanceof Integer)) {
                    Object value = args[0] instanceof String column ? rows.get(index[0]).get(column)
                            : rows.get(index[0]).values().iterator().next();
                    last[0] = value;
                    if (method.equals("getString")) return value == null ? null : value.toString();
                    if (method.equals("getLong")) return value == null ? 0L : ((Number) value).longValue();
                    if (method.equals("getInt")) return value == null ? 0 : ((Number) value).intValue();
                    if (method.equals("getBoolean")) return value != null && (Boolean) value;
                    if (method.equals("getTimestamp")) return (Timestamp) value;
                    if (method.equals("getDate")) return (Date) value;
                    if (method.equals("getBigDecimal")) return (BigDecimal) value;
                }
                return defaultValue(method);
            });
        }
    }

    @FunctionalInterface private interface Invocation { Object invoke(String method, Object[] args) throws Throwable; }
    @SuppressWarnings("unchecked") private static <T> T proxy(Class<T> type, Invocation invocation) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (instance, method, args) -> invocation.invoke(method.getName(), args == null ? new Object[0] : args));
    }
    private static Object defaultValue(String method) {
        return switch (method) {
            case "isClosed", "getAutoCommit", "next", "wasNull", "getBoolean" -> false;
            case "executeUpdate", "getInt" -> 0;
            case "getLong" -> 0L;
            case "getString" -> null;
            default -> null;
        };
    }
}
