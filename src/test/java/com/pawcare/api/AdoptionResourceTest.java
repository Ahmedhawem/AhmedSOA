package com.pawcare.api;

import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ApiException;
import com.pawcare.exception.TransactionException;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.UserRole;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** REST API proxy tests; these do not connect to MySQL. */
class AdoptionResourceTest {
    @Test
    void publicSearchUsesApprovedAvailableDaoQuery() {
        FakeDb db = new FakeDb();

        assertTrue(new AdoptionResource(new JdbcExecutor(db::connection)).listPublicAvailable().isEmpty());

        assertTrue(db.sql.get(0).contains("moderation_status = 'APPROVED'"));
        assertTrue(db.sql.get(0).contains("adoption_status = 'AVAILABLE'"));
    }

    @Test
    void listingDetailsReturnNotFoundWhenListingIsNotVisibleOrAbsent() {
        FakeDb db = new FakeDb();

        ApiException missing = assertThrows(ApiException.class,
                () -> new AdoptionResource(new JdbcExecutor(db::connection)).getPublicListing(93));

        assertEquals(404, missing.getStatus());
        assertTrue(db.sql.get(0).contains("FROM adoption_listings WHERE id = ?"));
    }

    @Test
    void requestSubmissionRequiresOwnerAndRequestDtoHasNoRequesterIdentity() {
        FakeDb db = new FakeDb();
        AdoptionResource resource = new AdoptionResource(new JdbcExecutor(db::connection));

        ApiException forbidden = assertThrows(ApiException.class, () -> resource.submitRequest(
                request(9, UserRole.VETERINARIAN), 1,
                new AdoptionResource.AdoptionRequestBody("I can care for this animal")));

        assertEquals(403, forbidden.getStatus());
        assertTrue(db.sql.isEmpty());
        assertEquals(List.of("motivationMessage"),
                java.util.Arrays.stream(AdoptionResource.AdoptionRequestBody.class.getRecordComponents())
                        .map(java.lang.reflect.RecordComponent::getName).toList());
    }

    @Test
    void myRequestsQueryUsesOnlyAuthenticatedRequesterId() {
        FakeDb db = new FakeDb();

        assertTrue(new AdoptionResource(new JdbcExecutor(db::connection))
                .listMyRequests(request(27, UserRole.OWNER)).isEmpty());

        assertTrue(db.sql.get(0).contains("WHERE requester_id = ?"));
        assertEquals(27L, db.parameters.get(0).get(1));
    }

    @Test
    void ownerListingManagementRejectsOtherRolesBeforeDatabaseAccess() {
        FakeDb db = new FakeDb();

        ApiException denied = assertThrows(ApiException.class,
                () -> new AdoptionResource(new JdbcExecutor(db::connection)).listMyListings(request(27, UserRole.ADMIN)));

        assertEquals(403, denied.getStatus());
        assertTrue(db.sql.isEmpty());
    }

    @Test
    void ownerAndApplicantIdentifiersAreNotAcceptedInWriteDtos() {
        assertEquals(List.of("title", "animalName", "speciesCode", "breedCode", "ageMonths", "sex", "description", "city"),
                java.util.Arrays.stream(AdoptionResource.ListingContentBody.class.getRecordComponents())
                        .map(java.lang.reflect.RecordComponent::getName).toList());
        assertEquals(List.of("decision", "responseNote"),
                java.util.Arrays.stream(AdoptionRequestResource.DecisionBody.class.getRecordComponents())
                        .map(java.lang.reflect.RecordComponent::getName).toList());
    }

    @Test
    void uncertainOrCommittedTransactionsPreserveNewPhotoButConfirmedRollbackDeletesIt(@TempDir Path mediaDir)
            throws Exception {
        AdoptionResource resource = resource(new FakeDb(), mediaDir);
        Files.writeString(mediaDir.resolve("committed.jpg"), "image");
        Files.writeString(mediaDir.resolve("unknown.jpg"), "image");
        Files.writeString(mediaDir.resolve("rolled-back.jpg"), "image");
        Files.writeString(mediaDir.resolve("validation.jpg"), "image");

        resource.cleanupNewPhotoAfterFailure("committed.jpg",
                new TransactionException("cleanup failed", null, TransactionException.Outcome.COMMITTED));
        resource.cleanupNewPhotoAfterFailure("unknown.jpg",
                new TransactionException("outcome uncertain", null, TransactionException.Outcome.UNKNOWN));
        resource.cleanupNewPhotoAfterFailure("rolled-back.jpg",
                new TransactionException("rolled back", null, TransactionException.Outcome.NOT_COMMITTED));
        resource.cleanupNewPhotoAfterFailure("validation.jpg", ApiException.badRequest("invalid request"));

        assertTrue(Files.exists(mediaDir.resolve("committed.jpg")));
        assertTrue(Files.exists(mediaDir.resolve("unknown.jpg")));
        assertFalse(Files.exists(mediaDir.resolve("rolled-back.jpg")));
        assertFalse(Files.exists(mediaDir.resolve("validation.jpg")));
    }

    @Test
    void oldPhotoIsDeletedOnlyAfterItHasNoListingReferences(@TempDir Path mediaDir) throws Exception {
        FakeDb db = new FakeDb();
        AdoptionResource resource = resource(db, mediaDir);
        Path oldPhoto = mediaDir.resolve("old-photo.jpg");
        Files.writeString(oldPhoto, "image");

        db.photoReferenced = true;
        resource.cleanupOldPhotoAfterCommit("old-photo.jpg", "new-photo.jpg");
        assertTrue(Files.exists(oldPhoto));

        db.photoReferenced = false;
        resource.cleanupOldPhotoAfterCommit("old-photo.jpg", "new-photo.jpg");
        assertFalse(Files.exists(oldPhoto));
    }

    private static HttpServletRequest request(long id, UserRole role) {
        return proxy(HttpServletRequest.class, (method, args) -> {
            if (method.equals("getAttribute") && AuthFilter.AUTHENTICATED_USER_ATTR.equals(args[0]))
                return new AuthenticatedUser(id, role);
            return defaultValue(returnType(method));
        });
    }

    private static final class FakeDb {
        final List<String> sql = new ArrayList<>();
        final List<Map<Integer, Object>> parameters = new ArrayList<>();
        boolean photoReferenced;
        Connection connection() {
            return proxy(Connection.class, (method, args) -> {
                if (method.equals("prepareStatement")) {
                    String query = (String) args[0]; sql.add(query); Map<Integer, Object> values = new LinkedHashMap<>();
                    parameters.add(values);
                    return proxy(PreparedStatement.class, (statementMethod, statementArgs) -> {
                        if (statementMethod.startsWith("set")) { values.put((Integer) statementArgs[0], statementArgs[1]); return null; }
                        if (statementMethod.equals("executeQuery"))
                            return emptyResultSet(query.contains("photo_path = ?") && photoReferenced);
                        return defaultValue(returnType(statementMethod));
                    });
                }
                return defaultValue(returnType(method));
            });
        }
    }

    private static ResultSet emptyResultSet(boolean hasRow) {
        boolean[] emitted = {false};
        return proxy(ResultSet.class, (method, args) -> {
            if (method.equals("next")) {
                if (hasRow && !emitted[0]) { emitted[0] = true; return true; }
                return false;
            }
            return defaultValue(returnType(method));
        });
    }

    private static AdoptionResource resource(FakeDb db, Path mediaDir) {
        return new AdoptionResource(new JdbcExecutor(db::connection),
                com.pawcare.service.CatalogXmlService.getDefaultInstance(),
                new com.pawcare.service.MediaStorageService(mediaDir));
    }

    @FunctionalInterface private interface Invocation { Object invoke(String method, Object[] args) throws Throwable; }
    @SuppressWarnings("unchecked") private static <T> T proxy(Class<T> type, Invocation invocation) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> invocation.invoke(method.getName(), args == null ? new Object[0] : args));
    }
    private static Class<?> returnType(String method) {
        return switch (method) { case "next", "wasNull" -> boolean.class; case "getLong" -> long.class;
            case "getInt", "executeUpdate" -> int.class; default -> Object.class; };
    }
    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == long.class) return 0L;
        if (type == int.class) return 0;
        return null;
    }
}
