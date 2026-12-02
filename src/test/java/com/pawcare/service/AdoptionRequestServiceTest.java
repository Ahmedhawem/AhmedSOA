package com.pawcare.service;

import com.pawcare.dao.AdoptionListingDao;
import com.pawcare.dao.AdoptionRequestDao;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ConflictException;
import com.pawcare.exception.DataAccessException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.TransactionException;
import com.pawcare.model.AdoptionRequest;
import com.pawcare.model.AdoptionRequestStatus;
import com.pawcare.model.AdoptionStatus;
import com.pawcare.model.ModerationStatus;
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

/** JDBC proxy tests for service workflow; no real MySQL concurrency is exercised. */
class AdoptionRequestServiceTest {
    private static final Timestamp CREATED = Timestamp.valueOf("2026-02-03 10:11:12");
    private static final Timestamp UPDATED = Timestamp.valueOf("2026-02-03 10:11:12");

    @Test
    void createsPendingRequestAfterListingLockAndDuplicateCheckInOneTransaction() {
        Fixture db = new Fixture();
        db.listingPresent = true;
        AdoptionRequestService service = service(db);

        AdoptionRequest created = service.createRequest(71, 28, "I can provide a safe home");

        assertEquals(new AdoptionRequest(501L, 71L, 28L, "I can provide a safe home",
                AdoptionRequestStatus.PENDING, null, CREATED.toLocalDateTime(), UPDATED.toLocalDateTime()), created);
        assertEquals(List.of("listing-lock", "pending-check", "request-insert", "request-readback"), db.events);
        assertTrue(db.sql.get(0).endsWith("FOR UPDATE"));
        assertEquals(71L, db.parameters.get(0).get(1));
        assertEquals(71L, db.parameters.get(1).get(1));
        assertEquals(28L, db.parameters.get(1).get(2));
        assertTrue(db.sql.get(2).startsWith("INSERT INTO adoption_requests"));
        assertEquals(71L, db.parameters.get(2).get(1));
        assertEquals(28L, db.parameters.get(2).get(2));
        assertEquals("I can provide a safe home", db.parameters.get(2).get(3));
        assertEquals(1, db.connectionOpenCalls.get());
        assertEquals(1, db.commits.get());
        assertEquals(0, db.rollbacks.get());
        assertEquals(1, db.connectionCloseCalls.get());
        assertEquals(db.statementsCreated.get(), db.statementsClosed.get());
        assertEquals(db.resultSetsCreated.get(), db.resultSetsClosed.get());
        assertTrue(db.preparedOnConnections.stream().allMatch(connection -> connection == db.connection));
    }

    @Test
    void missingListingThrowsExistingNotFoundExceptionAndRollsBack() {
        Fixture db = new Fixture();

        assertThrows(EntityNotFoundException.class, () -> service(db).createRequest(71, 28, "Motivation"));

        assertEquals(List.of("listing-lock"), db.events);
        assertEquals(0, db.commits.get());
        assertEquals(1, db.rollbacks.get());
        assertEquals(1, db.connectionCloseCalls.get());
    }

    @Test
    void unavailableListingThrowsConflictAndSkipsDuplicateCheck() {
        Fixture db = new Fixture();
        db.listingPresent = true;
        db.adoptionStatus = "CANCELLED";

        assertThrows(ConflictException.class, () -> service(db).createRequest(71, 28, "Motivation"));

        assertEquals(List.of("listing-lock"), db.events);
        assertEquals(0, db.commits.get());
        assertEquals(1, db.rollbacks.get());
        assertEquals(0, db.insertCalls.get());
    }

    @Test
    void unapprovedListingThrowsConflict() {
        Fixture db = new Fixture();
        db.listingPresent = true;
        db.moderationStatus = "PENDING_REVIEW";

        assertThrows(ConflictException.class, () -> service(db).createRequest(71, 28, "Motivation"));

        assertEquals(List.of("listing-lock"), db.events);
        assertEquals(0, db.insertCalls.get());
        assertEquals(1, db.rollbacks.get());
    }

    @Test
    void existingPendingRequestThrowsConflictWithoutInserting() {
        Fixture db = new Fixture();
        db.listingPresent = true;
        db.pendingRequestPresent = true;

        assertThrows(ConflictException.class, () -> service(db).createRequest(71, 28, "Motivation"));

        assertEquals(List.of("listing-lock", "pending-check"), db.events);
        assertEquals(0, db.insertCalls.get());
        assertEquals(0, db.commits.get());
        assertEquals(1, db.rollbacks.get());
    }

    @Test
    void jdbcFailureRemainsTechnicalAndRollsBack() {
        Fixture db = new Fixture();
        db.listingPresent = true;
        db.failPendingCheck = true;

        TransactionException failure = assertThrows(TransactionException.class,
                () -> service(db).createRequest(71, 28, "Motivation"));

        assertInstanceOf(DataAccessException.class, failure.getCause());
        assertInstanceOf(SQLException.class, failure.getCause().getCause());
        assertEquals(List.of("listing-lock", "pending-check"), db.events);
        assertEquals(0, db.insertCalls.get());
        assertEquals(1, db.rollbacks.get());
        assertEquals(1, db.connectionCloseCalls.get());
    }

    private static AdoptionRequestService service(Fixture db) {
        JdbcExecutor jdbc = new JdbcExecutor(db::openConnection);
        return new AdoptionRequestService(jdbc, new AdoptionListingDao(jdbc), new AdoptionRequestDao(jdbc));
    }

    private static LinkedHashMap<String, Object> listingRow() {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("id", 71L);
        row.put("publisher_id", 15L);
        row.put("animal_id", null);
        row.put("title", "A caring home");
        row.put("animal_name", "Milo");
        row.put("species_code", "DOG");
        row.put("breed_code", "MIXED");
        row.put("age_months", null);
        row.put("sex", "UNKNOWN");
        row.put("description", "Friendly dog");
        row.put("city", "Tunis");
        row.put("photo_path", null);
        row.put("adoption_status", "AVAILABLE");
        row.put("moderation_status", "APPROVED");
        row.put("moderation_reason", null);
        row.put("moderated_by", null);
        row.put("moderated_at", null);
        row.put("created_at", CREATED);
        row.put("updated_at", UPDATED);
        return row;
    }

    private static LinkedHashMap<String, Object> requestRow() {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("id", 501L);
        row.put("listing_id", 71L);
        row.put("requester_id", 28L);
        row.put("motivation_message", "I can provide a safe home");
        row.put("status", "PENDING");
        row.put("response_note", null);
        row.put("created_at", CREATED);
        row.put("updated_at", UPDATED);
        return row;
    }

    private static final class Fixture {
        private final AtomicInteger connectionOpenCalls = new AtomicInteger();
        private final AtomicInteger connectionCloseCalls = new AtomicInteger();
        private final AtomicInteger statementsCreated = new AtomicInteger();
        private final AtomicInteger statementsClosed = new AtomicInteger();
        private final AtomicInteger resultSetsCreated = new AtomicInteger();
        private final AtomicInteger resultSetsClosed = new AtomicInteger();
        private final AtomicInteger commits = new AtomicInteger();
        private final AtomicInteger rollbacks = new AtomicInteger();
        private final AtomicInteger insertCalls = new AtomicInteger();
        private final List<String> sql = new ArrayList<>();
        private final List<String> events = new ArrayList<>();
        private final List<Map<Integer, Object>> parameters = new ArrayList<>();
        private final List<Connection> preparedOnConnections = new ArrayList<>();
        private final Connection connection = connectionProxy();
        private boolean listingPresent;
        private boolean pendingRequestPresent;
        private boolean failPendingCheck;
        private boolean autoCommit = true;
        private boolean inserted;

        private String adoptionStatus = "AVAILABLE";
        private String moderationStatus = "APPROVED";

        private Connection openConnection() {
            connectionOpenCalls.incrementAndGet();
            return connection;
        }

        private Connection connectionProxy() {
            return proxy(Connection.class, (proxy, method, args) -> switch (method.getName()) {
                case "prepareStatement" -> {
                    String statementSql = (String) args[0];
                    sql.add(statementSql);
                    preparedOnConnections.add(connection);
                    statementsCreated.incrementAndGet();
                    yield preparedStatement(statementSql);
                }
                case "createStatement" -> throw new AssertionError("PreparedStatement is required");
                case "getAutoCommit" -> autoCommit;
                case "setAutoCommit" -> { autoCommit = (boolean) args[0]; yield null; }
                case "commit" -> { commits.incrementAndGet(); yield null; }
                case "rollback" -> { rollbacks.incrementAndGet(); yield null; }
                case "close" -> { connectionCloseCalls.incrementAndGet(); yield null; }
                default -> defaultValue(method.getReturnType());
            });
        }

        private PreparedStatement preparedStatement(String statementSql) {
            Map<Integer, Object> bound = new LinkedHashMap<>();
            parameters.add(bound);
            return proxy(PreparedStatement.class, (proxy, method, args) -> switch (method.getName()) {
                case "setLong", "setString" -> { bound.put((Integer) args[0], args[1]); yield null; }
                case "setNull" -> { bound.put((Integer) args[0], null); yield null; }
                case "executeQuery" -> {
                    if (statementSql.contains("FROM adoption_listings")) {
                        events.add("listing-lock");
                        LinkedHashMap<String, Object> listing = listingRow();
                        listing.put("adoption_status", adoptionStatus);
                        listing.put("moderation_status", moderationStatus);
                        yield resultSet(listingPresent ? List.of(listing) : List.of());
                    }
                    if (statementSql.startsWith("SELECT 1 FROM adoption_requests")) {
                        events.add("pending-check");
                        if (failPendingCheck) throw new SQLException("planned pending-check failure");
                        yield resultSet(pendingRequestPresent ? List.of(new LinkedHashMap<>()) : List.of());
                    }
                    if (statementSql.contains("FROM adoption_requests WHERE id = ?")) {
                        events.add("request-readback");
                        yield resultSet(inserted ? List.of(requestRow()) : List.of());
                    }
                    throw new SQLException("Unexpected query in fixture");
                }
                case "executeUpdate" -> {
                    if (!statementSql.startsWith("INSERT INTO adoption_requests")) {
                        throw new SQLException("Unexpected update in fixture");
                    }
                    events.add("request-insert");
                    insertCalls.incrementAndGet();
                    inserted = true;
                    yield 1;
                }
                case "getGeneratedKeys" -> resultSet(List.of(rowWithGeneratedId()));
                case "close" -> { statementsClosed.incrementAndGet(); yield null; }
                default -> defaultValue(method.getReturnType());
            });
        }

        private LinkedHashMap<String, Object> rowWithGeneratedId() {
            LinkedHashMap<String, Object> row = new LinkedHashMap<>();
            row.put("generated_id", 501L);
            return row;
        }

        private ResultSet resultSet(List<LinkedHashMap<String, Object>> rows) {
            resultSetsCreated.incrementAndGet();
            AtomicInteger cursor = new AtomicInteger(-1);
            AtomicBoolean lastWasNull = new AtomicBoolean();
            return proxy(ResultSet.class, (proxy, method, args) -> switch (method.getName()) {
                case "next" -> cursor.incrementAndGet() < rows.size();
                case "getLong", "getInt", "getString", "getBoolean", "getTimestamp" -> {
                    LinkedHashMap<String, Object> row = rows.get(cursor.get());
                    Object value = args[0] instanceof Integer column
                            ? new ArrayList<>(row.values()).get(column - 1)
                            : row.get((String) args[0]);
                    lastWasNull.set(value == null);
                    if (method.getName().equals("getLong")) yield value == null ? 0L : ((Number) value).longValue();
                    if (method.getName().equals("getInt")) yield value == null ? 0 : ((Number) value).intValue();
                    if (method.getName().equals("getBoolean")) yield value != null && (boolean) value;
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
