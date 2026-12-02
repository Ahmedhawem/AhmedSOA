package com.pawcare.dao;

import com.pawcare.model.AdoptionRequest;
import com.pawcare.model.AdoptionRequestStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** JDBC DAO for individual adoption requests; acceptance and transfer orchestration belong to the service. */
public final class AdoptionRequestDao {
    private static final String COLUMNS =
            "id, listing_id, requester_id, motivation_message, status, response_note, created_at, updated_at";
    private static final String FIND_BY_ID = "SELECT " + COLUMNS + " FROM adoption_requests WHERE id = ?";
    private static final String FIND_BY_ID_FOR_UPDATE = FIND_BY_ID + " FOR UPDATE";
    private static final String FIND_BY_LISTING_ID = "SELECT " + COLUMNS
            + " FROM adoption_requests WHERE listing_id = ? ORDER BY created_at, id";
    private static final String FIND_BY_REQUESTER_ID = "SELECT " + COLUMNS
            + " FROM adoption_requests WHERE requester_id = ? ORDER BY created_at DESC, id";
    private static final String EXISTS_PENDING_FOR_LISTING_AND_REQUESTER = """
            SELECT 1 FROM adoption_requests
            WHERE listing_id = ? AND requester_id = ? AND status = 'PENDING'
            LIMIT 1 FOR UPDATE
            """;
    private static final String INSERT = """
            INSERT INTO adoption_requests (listing_id, requester_id, motivation_message)
            VALUES (?, ?, ?)
            """;
    private static final String CANCEL_PENDING = """
            UPDATE adoption_requests SET status = 'CANCELLED'
            WHERE id = ? AND status = 'PENDING'
            """;
    private static final String REJECT_PENDING = """
            UPDATE adoption_requests SET status = 'REJECTED', response_note = ?
            WHERE id = ? AND status = 'PENDING'
            """;
    private static final String ACCEPT_PENDING = "UPDATE adoption_requests SET status = 'ACCEPTED', response_note = ? "
            + "WHERE id = ? AND listing_id = ? AND status = 'PENDING'";
    private static final String REJECT_OTHER_PENDING = "UPDATE adoption_requests SET status = 'REJECTED', "
            + "response_note = ? WHERE listing_id = ? AND id <> ? AND status = 'PENDING'";

    private final JdbcExecutor jdbc;

    public AdoptionRequestDao(JdbcExecutor jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    /** Returns empty when the primary key is absent. */
    public Optional<AdoptionRequest> findById(long id) {
        return jdbc.queryOne(FIND_BY_ID, statement -> statement.setLong(1, id), AdoptionRequestDao::map);
    }

    public Optional<AdoptionRequest> findByIdForUpdate(long id) {
        if (!jdbc.isTransactionActive()) throw new IllegalStateException("findByIdForUpdate doit être appelé dans une transaction JDBC.");
        return jdbc.queryOne(FIND_BY_ID_FOR_UPDATE, statement -> statement.setLong(1, id), AdoptionRequestDao::map);
    }

    /** Lists requests for a listing; listing ownership and authorization are service concerns. */
    public List<AdoptionRequest> findByListingId(long listingId) {
        return jdbc.queryList(FIND_BY_LISTING_ID,
                statement -> statement.setLong(1, listingId), AdoptionRequestDao::map);
    }

    /** Lists requests submitted by a requester; requester authorization is a service concern. */
    public List<AdoptionRequest> findByRequesterId(long requesterId) {
        return jdbc.queryList(FIND_BY_REQUESTER_ID,
                statement -> statement.setLong(1, requesterId), AdoptionRequestDao::map);
    }

    /**
     * Checks for an existing pending request using a locking read. Call this after
     * locking the parent listing and within the same shared transaction as create().
     */
    public boolean existsPendingForListingAndRequester(long listingId, long requesterId) {
        if (!jdbc.isTransactionActive()) {
            throw new IllegalStateException(
                    "existsPendingForListingAndRequester doit être appelé dans une transaction JDBC.");
        }
        return jdbc.queryOne(EXISTS_PENDING_FOR_LISTING_AND_REQUESTER, statement -> {
            statement.setLong(1, listingId);
            statement.setLong(2, requesterId);
        }, resultSet -> true).orElse(false);
    }

    /** Creates a PENDING request and reads back its generated ID and database timestamps. */
    public AdoptionRequest create(AdoptionRequest request) {
        Objects.requireNonNull(request, "request");
        if (request.id() != null) {
            throw new IllegalArgumentException("Une nouvelle demande d'adoption ne doit pas déjà avoir un id.");
        }
        if (request.status() != AdoptionRequestStatus.PENDING || request.responseNote() != null) {
            throw new IllegalArgumentException("Une nouvelle demande d'adoption doit être PENDING.");
        }

        return jdbc.inTransaction(connection -> {
            long id = insert(connection, request);
            return findById(connection, id).orElseThrow(
                    () -> new SQLException("La demande d'adoption insérée est introuvable dans la transaction."));
        });
    }

    /** Cancels a pending request; the service must verify the requesting user's authorization. */
    public boolean cancelPending(long id) {
        return jdbc.update(CANCEL_PENDING, statement -> statement.setLong(1, id)) == 1;
    }

    /** Rejects a pending request; multi-request rejection during acceptance is handled by the service transaction. */
    public boolean rejectPending(long id, String responseNote) {
        return jdbc.update(REJECT_PENDING, statement -> {
            setNullableString(statement, 1, responseNote);
            statement.setLong(2, id);
        }) == 1;
    }

    public boolean acceptPending(long listingId, long requestId, String responseNote) {
        return jdbc.update(ACCEPT_PENDING, statement -> {
            setNullableString(statement, 1, responseNote);
            statement.setLong(2, requestId);
            statement.setLong(3, listingId);
        }) == 1;
    }

    public int rejectOtherPending(long listingId, long acceptedRequestId, String responseNote) {
        return jdbc.update(REJECT_OTHER_PENDING, statement -> {
            setNullableString(statement, 1, responseNote);
            statement.setLong(2, listingId);
            statement.setLong(3, acceptedRequestId);
        });
    }

    private static long insert(Connection connection, AdoptionRequest request) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(INSERT, Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, request.listingId());
            statement.setLong(2, request.requesterId());
            statement.setString(3, request.motivationMessage());
            if (statement.executeUpdate() != 1) {
                throw new SQLException("L'insertion de la demande d'adoption n'a pas créé exactement une ligne.");
            }
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("MySQL n'a pas retourné l'id généré pour la demande d'adoption.");
                }
                long id = keys.getLong(1);
                if (keys.wasNull()) {
                    throw new SQLException("MySQL a retourné un id de demande d'adoption nul.");
                }
                return id;
            }
        }
    }

    private static Optional<AdoptionRequest> findById(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(FIND_BY_ID)) {
            statement.setLong(1, id);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? Optional.of(map(resultSet)) : Optional.empty();
            }
        }
    }

    private static AdoptionRequest map(ResultSet resultSet) throws SQLException {
        long id = resultSet.getLong("id");
        if (resultSet.wasNull()) throw new SQLException("La ligne adoption_requests contient un id nul.");
        long listingId = resultSet.getLong("listing_id");
        if (resultSet.wasNull()) throw new SQLException("La ligne adoption_requests contient un listing_id nul.");
        long requesterId = resultSet.getLong("requester_id");
        if (resultSet.wasNull()) throw new SQLException("La ligne adoption_requests contient un requester_id nul.");
        Timestamp createdAt = resultSet.getTimestamp("created_at");
        Timestamp updatedAt = resultSet.getTimestamp("updated_at");
        if (createdAt == null || updatedAt == null) {
            throw new SQLException("La ligne adoption_requests contient un timestamp obligatoire nul.");
        }
        AdoptionRequestStatus status;
        try {
            status = AdoptionRequestStatus.valueOf(resultSet.getString("status"));
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new SQLException("La ligne adoption_requests contient un statut invalide.", ex);
        }
        try {
            return new AdoptionRequest(id, listingId, requesterId, resultSet.getString("motivation_message"),
                    status, resultSet.getString("response_note"), createdAt.toLocalDateTime(),
                    updatedAt.toLocalDateTime());
        } catch (NullPointerException | IllegalArgumentException ex) {
            throw new SQLException("La ligne adoption_requests ne respecte pas les champs obligatoires.", ex);
        }
    }

    private static void setNullableString(PreparedStatement statement, int index, String value) throws SQLException {
        if (value == null) statement.setNull(index, Types.VARCHAR);
        else statement.setString(index, value);
    }
}
