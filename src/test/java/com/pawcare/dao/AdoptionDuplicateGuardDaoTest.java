package com.pawcare.dao;

import com.pawcare.exception.DataAccessException;
import com.pawcare.exception.TransactionException;
import com.pawcare.model.AdoptionListing;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** JDBC proxy tests; they do not verify real InnoDB locking or concurrency behavior. */
class AdoptionDuplicateGuardDaoTest {
    private static final Timestamp CREATED = Timestamp.valueOf("2026-01-02 03:04:05");
    private static final Timestamp UPDATED = Timestamp.valueOf("2026-01-03 04:05:06");

    @Test
    void listingLockUsesSelectForUpdateAndMapsTheLockedRow() {
        Fixture db = new Fixture();
        db.listingPresent = true;
        JdbcExecutor jdbc = jdbc(db);
        AdoptionListingDao dao = new AdoptionListingDao(jdbc);

        AdoptionListing found = jdbc.inTransaction(connection -> dao.findByIdForUpdate(71).orElseThrow());

        assertEquals(71L, found.id());
        assertEquals(15L, found.publisherId());
        assertEquals("Milo", found.animalName());
        assertTrue(db.sql.get(0).startsWith("SELECT id, publisher_id, animal_id"));
        assertTrue(db.sql.get(0).endsWith("FOR UPDATE"));
        assertEquals(71L, db.parameters.get(0).get(1));
        assertEquals(1, db.commits.get());
        assertEquals(1, db.connectionCloseCalls.get());
        assertEquals(1, db.statementsClosed.get());
        assertEquals(1, db.resultSetsClosed.get());
    }

    @Test
    void listingLockReturnsEmptyWhenListingIsMissing() {
        Fixture db = new Fixture();
        JdbcExecutor jdbc = jdbc(db);
        AdoptionListingDao dao = new AdoptionListingDao(jdbc);

        assertTrue(jdbc.inTransaction(connection -> dao.findByIdForUpdate(999)).isEmpty());
        assertEquals(999L, db.parameters.get(0).get(1));
    }

    @Test
    void pendingExistenceQueryBindsBothIdsAndUsesPendingLockingRead() {
        Fixture db = new Fixture();
        db.pendingRequestPresent = true;
        JdbcExecutor jdbc = jdbc(db);
        AdoptionRequestDao dao = new AdoptionRequestDao(jdbc);

        boolean exists = jdbc.inTransaction(connection -> dao.existsPendingForListingAndRequester(71, 28));
        assertTrue(exists);

        assertTrue(db.sql.get(0).contains("FROM adoption_requests"));
        assertTrue(db.sql.get(0).contains("listing_id = ? AND requester_id = ? AND status = 'PENDING'"));
        assertTrue(db.sql.get(0).contains("LIMIT 1 FOR UPDATE"));
        assertEquals(71L, db.parameters.get(0).get(1));
        assertEquals(28L, db.parameters.get(0).get(2));
    }

    @Test
    void missingPendingRequestReturnsFalse() {
        Fixture db = new Fixture();
        JdbcExecutor jdbc = jdbc(db);
        AdoptionRequestDao dao = new AdoptionRequestDao(jdbc);

        boolean exists = jdbc.inTransaction(connection -> dao.existsPendingForListingAndRequester(71, 28));
        assertFalse(exists);
    }

    @Test
    void bothDaoMethodsJoinOneSharedTransactionAndConnection() {
        Fixture db = new Fixture();
        db.listingPresent = true;
        JdbcExecutor jdbc = jdbc(db);
        AdoptionListingDao listings = new AdoptionListingDao(jdbc);
        AdoptionRequestDao requests = new AdoptionRequestDao(jdbc);

        jdbc.inTransaction(connection -> {
            assertTrue(listings.findByIdForUpdate(71).isPresent());
            assertFalse(requests.existsPendingForListingAndRequester(71, 28));
            return null;
        });

        assertEquals(1, db.connectionOpenCalls.get());
        assertEquals(2, db.preparedOnConnections.size());
        assertTrue(db.sql.get(0).endsWith("FOR UPDATE"));
        assertTrue(db.sql.get(1).contains("status = 'PENDING'"));
        assertTrue(db.sql.get(1).contains("LIMIT 1 FOR UPDATE"));
        assertSame(db.connection, db.preparedOnConnections.get(0));
        assertSame(db.connection, db.preparedOnConnections.get(1));
        assertEquals(1, db.commits.get());
        assertEquals(0, db.rollbacks.get());
        assertEquals(1, db.connectionCloseCalls.get());
        assertEquals(db.statementsCreated.get(), db.statementsClosed.get());
        assertEquals(db.resultSetsCreated.get(), db.resultSetsClosed.get());
    }

    @Test
    void lockingOperationsRejectCallsOutsideSharedTransaction() {
        Fixture db = new Fixture();
        JdbcExecutor jdbc = jdbc(db);

        assertThrows(IllegalStateException.class, () -> new AdoptionListingDao(jdbc).findByIdForUpdate(71));
        assertThrows(IllegalStateException.class,
                () -> new AdoptionRequestDao(jdbc).existsPendingForListingAndRequester(71, 28));
        assertEquals(0, db.connectionOpenCalls.get());
    }

    @Test
    void sqlFailureIsWrappedAndRollsBackSharedTransaction() {
        Fixture db = new Fixture();
        db.failQueries = true;
        JdbcExecutor jdbc = jdbc(db);
        AdoptionListingDao dao = new AdoptionListingDao(jdbc);

        TransactionException error = assertThrows(TransactionException.class,
                () -> jdbc.inTransaction(connection -> dao.findByIdForUpdate(71)));

        assertInstanceOf(DataAccessException.class, error.getCause());
        assertInstanceOf(SQLException.class, error.getCause().getCause());
        assertEquals(1, db.rollbacks.get());
        assertEquals(0, db.commits.get());
        assertEquals(1, db.connectionCloseCalls.get());
        assertEquals(1, db.statementsClosed.get());
        assertEquals(0, db.resultSetsClosed.get());
    }

    @Test
    void pendingExistenceSqlFailureIsWrappedAndRollsBackSharedTransaction() {
        Fixture db = new Fixture();
        db.failQueries = true;
        JdbcExecutor jdbc = jdbc(db);
        AdoptionRequestDao dao = new AdoptionRequestDao(jdbc);

        TransactionException error = assertThrows(TransactionException.class,
                () -> jdbc.inTransaction(connection -> dao.existsPendingForListingAndRequester(71, 28)));

        assertInstanceOf(DataAccessException.class, error.getCause());
        assertInstanceOf(SQLException.class, error.getCause().getCause());
        assertEquals(1, db.rollbacks.get());
        assertEquals(0, db.commits.get());
        assertEquals(1, db.connectionCloseCalls.get());
        assertEquals(1, db.statementsClosed.get());
    }

    private static JdbcExecutor jdbc(Fixture db) {
        return new JdbcExecutor(db::openConnection);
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

    private static final class Fixture {
        private final AtomicInteger connectionOpenCalls = new AtomicInteger();
        private final AtomicInteger connectionCloseCalls = new AtomicInteger();
        private final AtomicInteger statementsCreated = new AtomicInteger();
        private final AtomicInteger statementsClosed = new AtomicInteger();
        private final AtomicInteger resultSetsCreated = new AtomicInteger();
        private final AtomicInteger resultSetsClosed = new AtomicInteger();
        private final AtomicInteger commits = new AtomicInteger();
        private final AtomicInteger rollbacks = new AtomicInteger();
        private final List<String> sql = new ArrayList<>();
        private final List<Map<Integer, Object>> parameters = new ArrayList<>();
        private final List<Connection> preparedOnConnections = new ArrayList<>();
        private final Connection connection = connectionProxy();
        private boolean listingPresent;
        private boolean pendingRequestPresent;
        private boolean failQueries;
        private boolean autoCommit = true;

        private Connection openConnection() {
            connectionOpenCalls.incrementAndGet();
            return connection;
        }

        private Connection connectionProxy() {
            return proxy(Connection.class, (method, args) -> switch (method) {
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
                default -> null;
            });
        }

        private PreparedStatement preparedStatement(String statementSql) {
            Map<Integer, Object> bound = new LinkedHashMap<>();
            parameters.add(bound);
            return proxy(PreparedStatement.class, (method, args) -> switch (method) {
                case "setLong" -> { bound.put((Integer) args[0], args[1]); yield null; }
                case "executeQuery" -> {
                    if (failQueries) throw new SQLException("planned query failure");
                    boolean returnsRow = statementSql.contains("adoption_listings")
                            ? listingPresent
                            : pendingRequestPresent;
                    List<LinkedHashMap<String, Object>> rows = returnsRow && statementSql.contains("adoption_listings")
                            ? List.of(listingRow()) : returnsRow ? List.of(new LinkedHashMap<>()) : List.of();
                    resultSetsCreated.incrementAndGet();
                    yield resultSet(rows);
                }
                case "close" -> { statementsClosed.incrementAndGet(); yield null; }
                default -> null;
            });
        }

        private ResultSet resultSet(List<LinkedHashMap<String, Object>> rows) {
            AtomicInteger cursor = new AtomicInteger(-1);
            AtomicBoolean lastWasNull = new AtomicBoolean();
            return proxy(ResultSet.class, (method, args) -> switch (method) {
                case "next" -> cursor.incrementAndGet() < rows.size();
                case "getLong", "getInt", "getString", "getBoolean", "getTimestamp" -> {
                    Object value = rows.get(cursor.get()).get((String) args[0]);
                    lastWasNull.set(value == null);
                    if (method.equals("getLong")) yield value == null ? 0L : ((Number) value).longValue();
                    if (method.equals("getInt")) yield value == null ? 0 : ((Number) value).intValue();
                    if (method.equals("getBoolean")) yield value != null && (boolean) value;
                    yield value;
                }
                case "wasNull" -> lastWasNull.get();
                case "close" -> { resultSetsClosed.incrementAndGet(); yield null; }
                default -> null;
            });
        }
    }

    @FunctionalInterface
    private interface Handler {
        Object invoke(String method, Object[] args) throws Throwable;
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Handler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> handler.invoke(method.getName(), args));
    }

}
