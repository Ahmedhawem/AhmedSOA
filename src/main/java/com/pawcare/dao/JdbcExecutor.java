package com.pawcare.dao;

import com.pawcare.exception.DataAccessException;
import com.pawcare.exception.TransactionException;
import com.pawcare.exception.TransactionException.Outcome;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * JDBC primitives for DAO code. Connections opened by the factory are owned by this
 * executor and are closed here. Values in query/update statements are bound through
 * PreparedStatement. All DAO instances participating in a service transaction must share
 * this executor instance and run on the transaction's thread. TransactionWork borrows a
 * raw Connection; it must not close it, and this API does not prevent TransactionWork from
 * creating a Statement.
 */
public final class JdbcExecutor {
    private final ConnectionFactory connectionFactory;
    private final ThreadLocal<TransactionContext> transactionContext = new ThreadLocal<>();

    public JdbcExecutor(ConnectionFactory connectionFactory) {
        this.connectionFactory = Objects.requireNonNull(connectionFactory, "connectionFactory");
    }

    public <T> Optional<T> queryOne(String sql, SqlBinder binder, RowMapper<T> mapper) {
        try {
            return withConnection(connection -> {
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    binder.bind(statement);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        if (!resultSet.next()) {
                            return Optional.empty();
                        }
                        T row = mapper.map(resultSet);
                        if (resultSet.next()) {
                            throw new DataAccessException(
                                    "La requête attendait au plus une ligne mais en a retourné plusieurs.", null);
                        }
                        return Optional.of(row);
                    }
                }
            });
        } catch (SQLException ex) {
            throw markAndWrap(ex, "Échec d'une requête JDBC.");
        }
    }

    public <T> List<T> queryList(String sql, SqlBinder binder, RowMapper<T> mapper) {
        try {
            return withConnection(connection -> {
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    binder.bind(statement);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        List<T> rows = new ArrayList<>();
                        while (resultSet.next()) {
                            rows.add(mapper.map(resultSet));
                        }
                        return List.copyOf(rows);
                    }
                }
            });
        } catch (SQLException ex) {
            throw markAndWrap(ex, "Échec d'une requête JDBC.");
        }
    }

    public int update(String sql, SqlBinder binder) {
        try {
            return withConnection(connection -> {
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    binder.bind(statement);
                    return statement.executeUpdate();
                }
            });
        } catch (SQLException ex) {
            throw markAndWrap(ex, "Échec d'une mise à jour JDBC.");
        }
    }

    private <T> T withConnection(ConnectionWork<T> work) throws SQLException {
        TransactionContext active = transactionContext.get();
        if (active != null) {
            try {
                return work.execute(active.connection);
            } catch (RuntimeException | Error failure) {
                active.markRollbackOnly(failure);
                throw failure;
            }
        }

        try (Connection connection = connectionFactory.open()) {
            return work.execute(connection);
        }
    }

    private DataAccessException markAndWrap(SQLException failure, String message) {
        DataAccessException wrapped = new DataAccessException(message, failure);
        TransactionContext active = transactionContext.get();
        if (active != null) {
            active.markRollbackOnly(wrapped);
        }
        return wrapped;
    }

    boolean isTransactionActive() {
        return transactionContext.get() != null;
    }

    /**
     * Starts and owns a transaction on one connection, then closes that connection
     * after cleanup. DAO calls made through this same executor instance and thread join
     * the active transaction; nested calls do not commit, roll back, or close it. A
     * failure in a joined DAO operation marks the transaction rollback-only, even if
     * the caller catches that failure. The supplied work borrows the connection and
     * must not close it. An UNKNOWN outcome means the commit or rollback result could
     * not be established.
     *
     * <p>A service can compose existing DAO methods like this:</p>
     * <pre>{@code
     * jdbc.inTransaction(connection -> {
     *     User user = userDao.create(newUser);
     *     profileDao.create(profileFor(user.id()));
     *     return user;
     * });
     * }</pre>
     * Both DAOs must have been constructed with this same {@code jdbc} instance.
     */
    public <T> T inTransaction(TransactionWork<T> work) {
        Objects.requireNonNull(work, "work");
        TransactionContext active = transactionContext.get();
        if (active != null) {
            // DAO methods use inTransaction for their standalone writes. When called
            // inside a service transaction, join it instead of opening a second
            // connection or committing independently.
            try {
                return work.execute(active.connection);
            } catch (SQLException failure) {
                DataAccessException wrapped = new DataAccessException(
                        "Échec d'une opération JDBC dans une transaction partagée.", failure);
                active.markRollbackOnly(wrapped);
                throw wrapped;
            } catch (RuntimeException | Error failure) {
                active.markRollbackOnly(failure);
                throw failure;
            }
        }

        Connection connection;
        try {
            connection = connectionFactory.open();
        } catch (SQLException ex) {
            throw new DataAccessException("Impossible d'ouvrir une connexion JDBC.", ex);
        }

        boolean previousAutoCommit = true;
        boolean transactionStarted = false;
        boolean commitAttempted = false;
        boolean committed = false;
        boolean rollbackSucceeded = false;
        TransactionException transactionFailure = null;
        Throwable primaryFailure = null;
        TransactionContext context = null;
        T result = null;

        try {
            try {
                previousAutoCommit = connection.getAutoCommit();
                if (!previousAutoCommit) {
                    throw new IllegalStateException(
                            "La connexion doit être en autoCommit avant d'ouvrir une transaction.");
                }
                connection.setAutoCommit(false);
                transactionStarted = true;
                context = new TransactionContext(connection);
                transactionContext.set(context);
                result = work.execute(connection);
                if (context.rollbackOnly) {
                    primaryFailure = context.firstFailure != null
                            ? context.firstFailure
                            : new IllegalStateException("La transaction a été marquée pour rollback.");
                } else {
                    commitAttempted = true;
                    connection.commit();
                    committed = true;
                }
            } catch (Throwable caughtFailure) {
                primaryFailure = context != null && context.firstFailure != null
                        ? context.firstFailure
                        : caughtFailure;
                if (primaryFailure != caughtFailure) {
                    addSuppressed(primaryFailure, caughtFailure);
                }
            }

            if (primaryFailure != null) {
                if (transactionStarted) {
                    try {
                        connection.rollback();
                        rollbackSucceeded = true;
                    } catch (Throwable rollbackFailure) {
                        addSuppressed(primaryFailure, rollbackFailure);
                    }
                }

                Outcome outcome;
                if (commitAttempted) {
                    outcome = Outcome.UNKNOWN;
                } else if (!transactionStarted || rollbackSucceeded) {
                    outcome = Outcome.NOT_COMMITTED;
                } else {
                    outcome = Outcome.UNKNOWN;
                }
                transactionFailure = new TransactionException("Échec d'une transaction JDBC.", primaryFailure,
                        outcome);
            }

        } finally {
            // Clear the binding before restoring/closing so cleanup can never be
            // mistaken for a DAO operation in the transaction being completed.
            transactionContext.remove();
            // Never switch autoCommit back on while a failed rollback may have left
            // the transaction active: JDBC can commit when autoCommit becomes true.
            if (transactionStarted && (committed || rollbackSucceeded)) {
                try {
                    connection.setAutoCommit(previousAutoCommit);
                } catch (Throwable restorationFailure) {
                    if (transactionFailure == null) {
                        transactionFailure = new TransactionException(
                                "La transaction a été commitée, mais autoCommit n'a pas pu être restauré.",
                                restorationFailure,
                                Outcome.COMMITTED);
                    } else {
                        addSuppressed(transactionFailure, restorationFailure);
                    }
                }
            }

            try {
                connection.close();
            } catch (Throwable closeFailure) {
                if (transactionFailure == null) {
                    Outcome outcome = committed ? Outcome.COMMITTED : Outcome.UNKNOWN;
                    transactionFailure = new TransactionException(
                            "La connexion JDBC n'a pas pu être fermée après la transaction.", closeFailure, outcome);
                } else {
                    addSuppressed(transactionFailure, closeFailure);
                }
            }
        }

        if (transactionFailure != null) {
            throw transactionFailure;
        }
        return result;
    }

    @FunctionalInterface
    public interface ConnectionFactory {
        /** Returns a connection exclusively acquired for the executor to close. */
        Connection open() throws SQLException;
    }

    @FunctionalInterface
    public interface SqlBinder {
        void bind(PreparedStatement statement) throws SQLException;
    }

    @FunctionalInterface
    public interface RowMapper<T> {
        T map(ResultSet resultSet) throws SQLException;
    }

    @FunctionalInterface
    public interface TransactionWork<T> {
        T execute(Connection connection) throws SQLException;
    }

    @FunctionalInterface
    private interface ConnectionWork<T> {
        T execute(Connection connection) throws SQLException;
    }

    private static final class TransactionContext {
        private final Connection connection;
        private boolean rollbackOnly;
        private Throwable firstFailure;

        private TransactionContext(Connection connection) {
            this.connection = connection;
        }

        private void markRollbackOnly(Throwable failure) {
            rollbackOnly = true;
            if (firstFailure == null) {
                firstFailure = failure;
            }
        }
    }

    private static void addSuppressed(Throwable primary, Throwable secondary) {
        if (primary != secondary) {
            primary.addSuppressed(secondary);
        }
    }
}
