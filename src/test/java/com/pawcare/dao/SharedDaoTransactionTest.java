package com.pawcare.dao;

import com.pawcare.exception.TransactionException;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies that independent DAOs join one JdbcExecutor transaction and connection. */
class SharedDaoTransactionTest {

    @Test
    void twoDaoWritesShareOneConnectionAndCommitTogether() {
        Fixture fixture = new Fixture();
        JdbcExecutor jdbc = new JdbcExecutor(fixture::openConnection);
        AdoptionRequestDao requests = new AdoptionRequestDao(jdbc);
        AdoptionListingDao listings = new AdoptionListingDao(jdbc);

        jdbc.inTransaction(connection -> {
            requests.cancelPending(12L);
            listings.close(44L);
            return null;
        });

        assertEquals(1, fixture.connectionOpenCount.get());
        assertSame(fixture.connection, fixture.preparedOn.get(0));
        assertSame(fixture.connection, fixture.preparedOn.get(1));
        assertEquals(2, fixture.executedSql.size());
        assertEquals(1, fixture.commits.get());
        assertEquals(0, fixture.rollbacks.get());
        assertEquals(1, fixture.connectionCloseCount.get());
        assertEquals(2, fixture.statementsCreated.get());
        assertEquals(2, fixture.statementsClosed.get());
    }

    @Test
    void secondDaoWriteFailureRollsBackTheFirstAndClosesAllResources() {
        Fixture fixture = new Fixture();
        fixture.failOnSqlContaining = "UPDATE adoption_listings";
        JdbcExecutor jdbc = new JdbcExecutor(fixture::openConnection);
        AdoptionRequestDao requests = new AdoptionRequestDao(jdbc);
        AdoptionListingDao listings = new AdoptionListingDao(jdbc);

        TransactionException failure = assertThrows(TransactionException.class, () -> jdbc.inTransaction(connection -> {
            assertTrue(requests.cancelPending(12L));
            listings.close(44L);
            return null;
        }));

        assertEquals(TransactionException.Outcome.NOT_COMMITTED, failure.getOutcome());
        assertEquals(2, fixture.executedSql.size());
        assertEquals(0, fixture.commits.get());
        assertEquals(1, fixture.rollbacks.get());
        assertEquals(1, fixture.connectionCloseCount.get());
        assertEquals(fixture.statementsCreated.get(), fixture.statementsClosed.get());
    }

    @Test
    void nestedRuntimeExceptionMarksSharedTransactionRollbackOnlyEvenWhenCaught() {
        assertNestedFailureRollsBack(new IllegalStateException("runtime failure"));
    }

    @Test
    void nestedErrorMarksSharedTransactionRollbackOnlyEvenWhenCaught() {
        assertNestedFailureRollsBack(new AssertionError("error failure"));
    }

    private static void assertNestedFailureRollsBack(Throwable expectedFailure) {
        Fixture fixture = new Fixture();
        JdbcExecutor jdbc = new JdbcExecutor(fixture::openConnection);

        TransactionException failure = assertThrows(TransactionException.class, () -> jdbc.inTransaction(connection -> {
            try {
                jdbc.inTransaction(nested -> {
                    if (expectedFailure instanceof Error error) throw error;
                    throw (RuntimeException) expectedFailure;
                });
            } catch (RuntimeException | Error caught) {
                assertSame(expectedFailure, caught);
                // Even when application code catches a failed DAO/transaction call,
                // the joined transaction must not be allowed to commit.
            }
            return null;
        }));

        assertSame(expectedFailure, failure.getCause());
        assertEquals(TransactionException.Outcome.NOT_COMMITTED, failure.getOutcome());
        assertEquals(1, fixture.connectionOpenCount.get());
        assertEquals(0, fixture.commits.get());
        assertEquals(1, fixture.rollbacks.get());
        assertEquals(1, fixture.connectionCloseCount.get());
    }

    private static final class Fixture {
        private final AtomicInteger connectionOpenCount = new AtomicInteger();
        private final AtomicInteger connectionCloseCount = new AtomicInteger();
        private final AtomicInteger statementsCreated = new AtomicInteger();
        private final AtomicInteger statementsClosed = new AtomicInteger();
        private final AtomicInteger commits = new AtomicInteger();
        private final AtomicInteger rollbacks = new AtomicInteger();
        private final List<Connection> preparedOn = new ArrayList<>();
        private final List<String> executedSql = new ArrayList<>();
        private final Connection connection = connectionProxy();
        private String failOnSqlContaining;

        private Connection openConnection() {
            connectionOpenCount.incrementAndGet();
            return connection;
        }

        private Connection connectionProxy() {
            return proxy(Connection.class, (method, args) -> switch (method) {
                case "getAutoCommit" -> true;
                case "setAutoCommit", "rollback" -> {
                    if (method.equals("rollback")) rollbacks.incrementAndGet();
                    yield null;
                }
                case "commit" -> { commits.incrementAndGet(); yield null; }
                case "close" -> { connectionCloseCount.incrementAndGet(); yield null; }
                case "prepareStatement" -> {
                    preparedOn.add(connection);
                    statementsCreated.incrementAndGet();
                    yield statementProxy((String) args[0]);
                }
                case "createStatement" -> throw new AssertionError("DAO SQL must use PreparedStatement");
                default -> null;
            });
        }

        private PreparedStatement statementProxy(String sql) {
            return proxy(PreparedStatement.class, (method, args) -> switch (method) {
                case "setLong", "setString", "setNull" -> null;
                case "executeUpdate" -> {
                    executedSql.add(sql);
                    if (failOnSqlContaining != null && sql.contains(failOnSqlContaining)) {
                        throw new SQLException("planned second DAO write failure");
                    }
                    yield 1;
                }
                case "close" -> { statementsClosed.incrementAndGet(); yield null; }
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
