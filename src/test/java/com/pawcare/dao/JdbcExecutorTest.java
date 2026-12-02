package com.pawcare.dao;

import com.pawcare.exception.DataAccessException;
import com.pawcare.exception.TransactionException;
import com.pawcare.exception.TransactionException.Outcome;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class JdbcExecutorTest {
    @Test
    void updateBindsValuesThroughPreparedStatementAndClosesOwnedResources() {
        Fixture fixture = new Fixture();
        JdbcExecutor executor = new JdbcExecutor(() -> fixture.connection);

        int count = executor.update("UPDATE users SET active = ? WHERE id = ?", statement -> {
            statement.setBoolean(1, false);
            statement.setLong(2, 17L);
        });

        assertEquals(1, count);
        assertEquals(false, fixture.parameters.get(1));
        assertEquals(17L, fixture.parameters.get(2));
        assertTrue(fixture.preparedSql.startsWith("UPDATE users"));
        assertTrue(fixture.statementClosed.get());
        assertEquals(1, fixture.connectionCloseCalls.get());
    }

    @Test
    void queryOneMapsRowsAndClosesResultSetAndUsesIndependentEmptyResult() {
        Fixture rowFixture = new Fixture();
        rowFixture.resultValue = "Milo";
        JdbcExecutor rowExecutor = new JdbcExecutor(() -> rowFixture.connection);

        Optional<String> found = rowExecutor.queryOne("SELECT name FROM animals WHERE id = ?",
                statement -> statement.setLong(1, 3L), resultSet -> resultSet.getString("name"));

        assertEquals(Optional.of("Milo"), found);
        assertEquals(3L, rowFixture.parameters.get(1));
        assertTrue(rowFixture.resultSetClosed.get());
        assertTrue(rowFixture.statementClosed.get());
        assertEquals(1, rowFixture.connectionCloseCalls.get());

        Fixture emptyFixture = new Fixture();
        emptyFixture.rowCount = 0;
        JdbcExecutor emptyExecutor = new JdbcExecutor(() -> emptyFixture.connection);
        assertTrue(emptyExecutor.queryOne("SELECT name FROM animals WHERE id = ?",
                statement -> statement.setLong(1, 99L), resultSet -> resultSet.getString("name")).isEmpty());
        assertEquals(1, emptyFixture.resultSetNextCalls.get());
        assertTrue(emptyFixture.resultSetClosed.get());
    }

    @Test
    void queryOneStopsOnSecondRowAndClosesResources() {
        Fixture fixture = new Fixture();
        fixture.rowCount = 1_000;
        JdbcExecutor executor = new JdbcExecutor(() -> fixture.connection);

        assertThrows(DataAccessException.class, () -> executor.queryOne("SELECT name FROM animals",
                statement -> { }, resultSet -> resultSet.getString("name")));

        assertEquals(2, fixture.resultSetNextCalls.get());
        assertTrue(fixture.resultSetClosed.get());
        assertTrue(fixture.statementClosed.get());
        assertEquals(1, fixture.connectionCloseCalls.get());
    }

    @Test
    void wrapsSqlFailuresAndClosesResources() {
        Fixture fixture = new Fixture();
        fixture.failOnExecute = true;
        JdbcExecutor executor = new JdbcExecutor(() -> fixture.connection);

        DataAccessException error = assertThrows(DataAccessException.class,
                () -> executor.update("DELETE FROM animals WHERE id = ?", statement -> statement.setLong(1, 1L)));

        assertInstanceOf(SQLException.class, error.getCause());
        assertTrue(fixture.statementClosed.get());
        assertEquals(1, fixture.connectionCloseCalls.get());
    }

    @Test
    void commitsSuccessfulTransactionAndClosesExecutorOwnedConnection() {
        Fixture fixture = new Fixture();
        JdbcExecutor executor = new JdbcExecutor(() -> fixture.connection);

        String result = executor.inTransaction(connection -> {
            assertFalse(connection.isClosed());
            return "done";
        });

        assertEquals("done", result);
        assertEquals(1, fixture.commits.get());
        assertEquals(0, fixture.rollbacks.get());
        assertEquals(java.util.List.of(false, true), fixture.autoCommitChanges);
        assertEquals(1, fixture.connectionCloseCalls.get());
    }

    @Test
    void rollsBackRuntimeAndErrorFailuresAndPreservesTheInitialFailure() {
        Fixture runtimeFixture = new Fixture();
        JdbcExecutor runtimeExecutor = new JdbcExecutor(() -> runtimeFixture.connection);
        IllegalStateException businessFailure = new IllegalStateException("business failure");

        TransactionException runtimeError = assertThrows(TransactionException.class,
                () -> runtimeExecutor.inTransaction(connection -> { throw businessFailure; }));

        assertSame(businessFailure, runtimeError.getCause());
        assertEquals(Outcome.NOT_COMMITTED, runtimeError.getOutcome());
        assertEquals(1, runtimeFixture.rollbacks.get());
        assertEquals(0, runtimeFixture.commits.get());
        assertEquals(java.util.List.of(false, true), runtimeFixture.autoCommitChanges);
        assertEquals(1, runtimeFixture.connectionCloseCalls.get());

        Fixture errorFixture = new Fixture();
        JdbcExecutor errorExecutor = new JdbcExecutor(() -> errorFixture.connection);
        AssertionError processingError = new AssertionError("processing error");

        TransactionException error = assertThrows(TransactionException.class,
                () -> errorExecutor.inTransaction(connection -> { throw processingError; }));

        assertSame(processingError, error.getCause());
        assertEquals(Outcome.NOT_COMMITTED, error.getOutcome());
        assertEquals(1, errorFixture.rollbacks.get());
    }

    @Test
    void commitFailureIsReportedAsUnknownAndRollbackIsAttempted() {
        Fixture fixture = new Fixture();
        fixture.failCommit = true;
        JdbcExecutor executor = new JdbcExecutor(() -> fixture.connection);

        TransactionException error = assertThrows(TransactionException.class,
                () -> executor.inTransaction(connection -> "result"));

        assertEquals(Outcome.UNKNOWN, error.getOutcome());
        assertInstanceOf(SQLException.class, error.getCause());
        assertEquals(1, fixture.commits.get());
        assertEquals(1, fixture.rollbacks.get());
        assertEquals(java.util.List.of(false, true), fixture.autoCommitChanges);
    }

    @Test
    void rollbackFailureDoesNotRestoreAutoCommitAndKeepsBothFailures() {
        Fixture fixture = new Fixture();
        fixture.failRollback = true;
        JdbcExecutor executor = new JdbcExecutor(() -> fixture.connection);
        IllegalArgumentException initialFailure = new IllegalArgumentException("initial failure");

        TransactionException error = assertThrows(TransactionException.class,
                () -> executor.inTransaction(connection -> { throw initialFailure; }));

        assertSame(initialFailure, error.getCause());
        assertEquals(Outcome.UNKNOWN, error.getOutcome());
        assertEquals(1, initialFailure.getSuppressed().length);
        assertEquals("rollback failure", initialFailure.getSuppressed()[0].getMessage());
        assertEquals(java.util.List.of(false), fixture.autoCommitChanges);
        assertEquals(1, fixture.connectionCloseCalls.get());
    }

    @Test
    void restorationFailureAfterCommitReportsCommittedOutcome() {
        Fixture fixture = new Fixture();
        fixture.failRestoreAutoCommit = true;
        JdbcExecutor executor = new JdbcExecutor(() -> fixture.connection);

        TransactionException error = assertThrows(TransactionException.class,
                () -> executor.inTransaction(connection -> "already committed"));

        assertEquals(Outcome.COMMITTED, error.getOutcome());
        assertEquals("restore failure", error.getCause().getMessage());
        assertEquals(1, fixture.commits.get());
        assertEquals(0, fixture.rollbacks.get());
        assertEquals(1, fixture.connectionCloseCalls.get());
    }

    @Test
    void restorationFailureAfterRollbackIsSuppressedWithoutMaskingInitialFailure() {
        Fixture fixture = new Fixture();
        fixture.failRestoreAutoCommit = true;
        JdbcExecutor executor = new JdbcExecutor(() -> fixture.connection);
        IllegalStateException initialFailure = new IllegalStateException("initial failure");

        TransactionException error = assertThrows(TransactionException.class,
                () -> executor.inTransaction(connection -> { throw initialFailure; }));

        assertSame(initialFailure, error.getCause());
        assertEquals(Outcome.NOT_COMMITTED, error.getOutcome());
        assertEquals(1, error.getSuppressed().length);
        assertEquals("restore failure", error.getSuppressed()[0].getMessage());
    }

    @Test
    void closeFailureAfterCommitReportsThatTheOperationWasCommitted() {
        Fixture fixture = new Fixture();
        fixture.failClose = true;
        JdbcExecutor executor = new JdbcExecutor(() -> fixture.connection);

        TransactionException error = assertThrows(TransactionException.class,
                () -> executor.inTransaction(connection -> "committed"));

        assertEquals(Outcome.COMMITTED, error.getOutcome());
        assertEquals("close failure", error.getCause().getMessage());
        assertEquals(1, fixture.commits.get());
    }

    private static final class Fixture {
        private final Map<Integer, Object> parameters = new HashMap<>();
        private final java.util.List<Boolean> autoCommitChanges = new java.util.ArrayList<>();
        private final AtomicBoolean statementClosed = new AtomicBoolean();
        private final AtomicBoolean resultSetClosed = new AtomicBoolean();
        private final AtomicInteger connectionCloseCalls = new AtomicInteger();
        private final AtomicInteger commits = new AtomicInteger();
        private final AtomicInteger rollbacks = new AtomicInteger();
        private final AtomicInteger resultSetNextCalls = new AtomicInteger();
        private String preparedSql;
        private String resultValue = "value";
        private int rowCount = 1;
        private boolean autoCommit = true;
        private boolean failOnExecute;
        private boolean failCommit;
        private boolean failRollback;
        private boolean failRestoreAutoCommit;
        private boolean failClose;

        private final Connection connection = proxy(Connection.class, (proxy, method, args) -> switch (method.getName()) {
            case "prepareStatement" -> {
                preparedSql = (String) args[0];
                yield preparedStatement();
            }
            case "getAutoCommit" -> autoCommit;
            case "setAutoCommit" -> {
                boolean nextAutoCommit = (boolean) args[0];
                autoCommitChanges.add(nextAutoCommit);
                if (nextAutoCommit && failRestoreAutoCommit) throw new SQLException("restore failure");
                autoCommit = nextAutoCommit;
                yield null;
            }
            case "commit" -> {
                commits.incrementAndGet();
                if (failCommit) throw new SQLException("commit failure");
                yield null;
            }
            case "rollback" -> {
                rollbacks.incrementAndGet();
                if (failRollback) throw new SQLException("rollback failure");
                yield null;
            }
            case "close" -> {
                connectionCloseCalls.incrementAndGet();
                if (failClose) throw new SQLException("close failure");
                yield null;
            }
            case "isClosed" -> connectionCloseCalls.get() > 0 && !failClose;
            default -> defaultValue(method.getReturnType());
        });

        private PreparedStatement preparedStatement() {
            return proxy(PreparedStatement.class, (proxy, method, args) -> switch (method.getName()) {
                case "setBoolean", "setLong", "setString", "setObject" -> {
                    parameters.put((Integer) args[0], args[1]); yield null;
                }
                case "executeUpdate" -> {
                    if (failOnExecute) throw new SQLException("planned failure");
                    yield 1;
                }
                case "executeQuery" -> resultSet();
                case "close" -> { statementClosed.set(true); yield null; }
                default -> defaultValue(method.getReturnType());
            });
        }

        private ResultSet resultSet() {
            AtomicInteger cursor = new AtomicInteger();
            return proxy(ResultSet.class, (proxy, method, args) -> switch (method.getName()) {
                case "next" -> {
                    resultSetNextCalls.incrementAndGet();
                    yield cursor.getAndIncrement() < rowCount;
                }
                case "getString" -> resultValue;
                case "close" -> { resultSetClosed.set(true); yield null; }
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
