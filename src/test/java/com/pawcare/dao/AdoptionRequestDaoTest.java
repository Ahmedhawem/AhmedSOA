package com.pawcare.dao;

import com.pawcare.exception.DataAccessException;
import com.pawcare.model.AdoptionRequest;
import com.pawcare.model.AdoptionRequestStatus;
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
class AdoptionRequestDaoTest {
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 1, 2, 3, 4, 5);
    private static final LocalDateTime UPDATED = LocalDateTime.of(2026, 1, 3, 4, 5, 6);

    @Test
    void findByIdMapsAllFieldsStatusAndTimestamps() {
        FakeDb db = new FakeDb();
        db.rows.put(61L, row(61, 20, 30, "I can provide a safe home", "PENDING", null, CREATED, UPDATED));

        AdoptionRequest found = dao(db).findById(61).orElseThrow();

        assertEquals(new AdoptionRequest(61L, 20L, 30L, "I can provide a safe home",
                AdoptionRequestStatus.PENDING, null, CREATED, UPDATED), found);
        assertEquals(61L, db.parameters.get(0).get(1));
        assertTrue(db.allPrepared);
    }

    @Test
    void nullableResponseNoteMapsCorrectlyForRejectedRequest() {
        FakeDb db = new FakeDb();
        db.rows.put(62L, row(62, 20, 30, "Motivation", "REJECTED", "Application incomplete", CREATED, UPDATED));

        AdoptionRequest found = dao(db).findById(62).orElseThrow();

        assertEquals(AdoptionRequestStatus.REJECTED, found.status());
        assertEquals("Application incomplete", found.responseNote());
    }

    @Test
    void findByListingIdAndRequesterIdFilterAndBindIdentifiers() {
        FakeDb db = new FakeDb();
        db.rows.put(1L, row(1, 20, 30, "A", "PENDING", null, CREATED, UPDATED));
        db.rows.put(2L, row(2, 20, 31, "B", "CANCELLED", null, CREATED.plusDays(1), UPDATED));
        db.rows.put(3L, row(3, 21, 30, "C", "ACCEPTED", null, CREATED.plusDays(2), UPDATED));
        AdoptionRequestDao dao = dao(db);

        assertEquals(2, dao.findByListingId(20).size());
        assertEquals(20L, db.parameters.get(0).get(1));
        assertEquals(2, dao.findByRequesterId(30).size());
        assertEquals(30L, db.parameters.get(1).get(1));
        assertTrue(db.sql.get(0).contains("WHERE listing_id = ?"));
        assertTrue(db.sql.get(1).contains("WHERE requester_id = ?"));
    }

    @Test
    void findByIdReturnsEmptyWhenMissing() {
        assertTrue(dao(new FakeDb()).findById(800).isEmpty());
    }

    @Test
    void createReturnsGeneratedIdPendingStatusAndDatabaseTimestamps() {
        FakeDb db = new FakeDb();
        AdoptionRequest input = new AdoptionRequest(null, 20L, 30L, "I can provide a safe home",
                AdoptionRequestStatus.PENDING, null, null, null);

        AdoptionRequest created = dao(db).create(input);

        assertEquals(101L, created.id());
        assertEquals(20L, created.listingId());
        assertEquals(30L, created.requesterId());
        assertEquals("I can provide a safe home", created.motivationMessage());
        assertEquals(AdoptionRequestStatus.PENDING, created.status());
        assertNull(created.responseNote());
        assertEquals(CREATED, created.createdAt());
        assertEquals(UPDATED, created.updatedAt());
        assertEquals(20L, db.parameters.get(0).get(1));
        assertEquals(30L, db.parameters.get(0).get(2));
        assertEquals("I can provide a safe home", db.parameters.get(0).get(3));
        assertEquals(1, db.commits);
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementsClosed.get());
        assertTrue(db.resultSetsClosed.get());
    }

    @Test
    void cancelAndRejectOnlyChangePendingRequests() {
        FakeDb db = new FakeDb();
        db.rows.put(61L, row(61, 20, 30, "A", "PENDING", null, CREATED, UPDATED));
        db.rows.put(62L, row(62, 20, 31, "B", "PENDING", null, CREATED, UPDATED));
        db.rows.put(63L, row(63, 20, 32, "C", "ACCEPTED", null, CREATED, UPDATED));
        AdoptionRequestDao dao = dao(db);

        assertTrue(dao.cancelPending(61));
        assertEquals("CANCELLED", db.rows.get(61L).get("status"));
        assertFalse(dao.cancelPending(61));
        assertTrue(dao.rejectPending(62, "Does not meet listing conditions"));
        assertEquals("REJECTED", db.rows.get(62L).get("status"));
        assertEquals("Does not meet listing conditions", db.rows.get(62L).get("response_note"));
        assertFalse(dao.rejectPending(63, null));
        assertTrue(db.sql.stream().allMatch(sql -> sql.contains("WHERE id = ? AND status = 'PENDING'")));
    }

    @Test
    void jdbcErrorsAreWrappedWithoutLeakingMotivationAndCloseResources() {
        FakeDb db = new FakeDb();
        db.failQueries = true;

        DataAccessException error = assertThrows(DataAccessException.class, () -> dao(db).findById(61));

        assertEquals("Échec d'une requête JDBC.", error.getMessage());
        assertInstanceOf(SQLException.class, error.getCause());
        assertFalse(error.getMessage().contains("safe home"));
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementsClosed.get());
        assertTrue(db.resultSetsClosed.get());
    }

    @Test
    void createRejectsPersistedOrNonPendingInput() {
        FakeDb db = new FakeDb();
        AdoptionRequestDao dao = dao(db);
        assertThrows(IllegalArgumentException.class, () -> dao.create(new AdoptionRequest(1L, 20L, 30L,
                "A", AdoptionRequestStatus.PENDING, null, CREATED, UPDATED)));
        assertThrows(IllegalArgumentException.class, () -> dao.create(new AdoptionRequest(null, 20L, 30L,
                "A", AdoptionRequestStatus.ACCEPTED, null, null, null)));
        assertTrue(db.sql.isEmpty());
    }

    private static AdoptionRequestDao dao(FakeDb db) {
        return new AdoptionRequestDao(new JdbcExecutor(db::connection));
    }

    private static LinkedHashMap<String, Object> row(long id, long listingId, long requesterId,
            String motivation, String status, String responseNote, LocalDateTime createdAt, LocalDateTime updatedAt) {
        LinkedHashMap<String, Object> values = new LinkedHashMap<>();
        values.put("id", id);
        values.put("listing_id", listingId);
        values.put("requester_id", requesterId);
        values.put("motivation_message", motivation);
        values.put("status", status);
        values.put("response_note", responseNote);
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
                case "setLong", "setString", "setNull" -> {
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
            if (query.startsWith("INSERT INTO adoption_requests")) {
                long id = nextId++;
                rows.put(id, row(id, ((Number) p.get(1)).longValue(), ((Number) p.get(2)).longValue(),
                        (String) p.get(3), "PENDING", null, CREATED, UPDATED));
                return 1;
            }
            if (query.contains("SET status = 'CANCELLED'")) {
                LinkedHashMap<String, Object> value = rows.get(((Number) p.get(1)).longValue());
                if (value == null || !"PENDING".equals(value.get("status"))) return 0;
                value.put("status", "CANCELLED");
                return 1;
            }
            if (query.contains("SET status = 'REJECTED'")) {
                LinkedHashMap<String, Object> value = rows.get(((Number) p.get(2)).longValue());
                if (value == null || !"PENDING".equals(value.get("status"))) return 0;
                value.put("status", "REJECTED");
                value.put("response_note", p.get(1));
                return 1;
            }
            throw new AssertionError("Unexpected update SQL: " + query);
        }

        private List<Map<String, Object>> select(String query, Map<Integer, Object> p) {
            if (query.contains("FROM adoption_requests WHERE id = ?")) {
                Map<String, Object> match = rows.get(((Number) p.get(1)).longValue());
                return match == null ? List.of() : List.of(match);
            }
            String filter = query.contains("WHERE listing_id = ?") ? "listing_id"
                    : query.contains("WHERE requester_id = ?") ? "requester_id" : null;
            if (filter != null) {
                long wanted = ((Number) p.get(1)).longValue();
                return rows.values().stream()
                        .filter(value -> ((Number) value.get(filter)).longValue() == wanted)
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
