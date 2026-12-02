package com.pawcare.dao;

import com.pawcare.model.LostFoundReport;
import com.pawcare.model.ModerationStatus;
import com.pawcare.model.ReportStatus;
import com.pawcare.model.ReportType;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** JDBC DAO for lost-and-found reports; reporter ownership and workflow validation belong to services. */
public final class LostFoundReportDao {
    private static final String COLUMNS = "id, reporter_id, report_type, animal_name, species_code, breed_code, "
            + "description, photo_path, event_date, location, contact_phone, status, moderation_status, "
            + "moderation_reason, moderated_by, moderated_at, created_at, updated_at";
    private static final String FIND_BY_ID = "SELECT " + COLUMNS + " FROM lost_found_reports WHERE id = ?";
    private static final String FIND_BY_REPORTER_ID = "SELECT " + COLUMNS
            + " FROM lost_found_reports WHERE reporter_id = ? ORDER BY created_at DESC, id";
    private static final String FIND_APPROVED = "SELECT " + COLUMNS + " FROM lost_found_reports "
            + "WHERE moderation_status = 'APPROVED' ORDER BY event_date DESC, id";
    private static final String FIND_PENDING_MODERATION = "SELECT " + COLUMNS + " FROM lost_found_reports "
            + "WHERE moderation_status = 'PENDING_REVIEW' ORDER BY created_at, id";
    private static final String INSERT = """
            INSERT INTO lost_found_reports
                (reporter_id, report_type, animal_name, species_code, breed_code, description,
                 photo_path, event_date, location, contact_phone, status)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String UPDATE_STATUS = """
            UPDATE lost_found_reports SET status = ?
            WHERE id = ? AND status = ?
            """;
    private static final String MODERATE = """
            UPDATE lost_found_reports
            SET moderation_status = ?, moderation_reason = ?, moderated_by = ?, moderated_at = CURRENT_TIMESTAMP
            WHERE id = ? AND moderation_status = 'PENDING_REVIEW'
            """;

    private final JdbcExecutor jdbc;

    public LostFoundReportDao(JdbcExecutor jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    /** Returns empty when the primary key is absent. */
    public Optional<LostFoundReport> findById(long id) {
        return jdbc.queryOne(FIND_BY_ID, statement -> statement.setLong(1, id), LostFoundReportDao::map);
    }

    /** Lists reports created by a reporter; access authorization is a service concern. */
    public List<LostFoundReport> findByReporterId(long reporterId) {
        return jdbc.queryList(FIND_BY_REPORTER_ID,
                statement -> statement.setLong(1, reporterId), LostFoundReportDao::map);
    }

    /** Lists approved reports for public search; search filters can be applied by the service. */
    public List<LostFoundReport> findApproved() {
        return jdbc.queryList(FIND_APPROVED, statement -> { }, LostFoundReportDao::map);
    }

    /** Lists reports waiting for Admin moderation. */
    public List<LostFoundReport> findPendingModeration() {
        return jdbc.queryList(FIND_PENDING_MODERATION, statement -> { }, LostFoundReportDao::map);
    }

    /** Creates a report in its initial type-derived status and pending moderation. */
    public LostFoundReport create(LostFoundReport report) {
        Objects.requireNonNull(report, "report");
        if (report.id() != null) {
            throw new IllegalArgumentException("Un nouveau signalement ne doit pas déjà avoir un id.");
        }
        ReportStatus initialStatus = report.reportType() == ReportType.LOST ? ReportStatus.LOST : ReportStatus.FOUND;
        if (report.status() != initialStatus || report.moderationStatus() != ModerationStatus.PENDING_REVIEW
                || report.moderationReason() != null || report.moderatedBy() != null || report.moderatedAt() != null) {
            throw new IllegalArgumentException("Un nouveau signalement doit commencer en attente de modération.");
        }

        return jdbc.inTransaction(connection -> {
            long id = insert(connection, report);
            return findById(connection, id).orElseThrow(
                    () -> new SQLException("Le signalement inséré est introuvable dans la transaction."));
        });
    }

    /**
     * Performs a compare-and-set status write. The service validates the documented
     * LOST/FOUND -> RECOVERED -> CLOSED workflow and reporter authorization.
     */
    public boolean updateStatus(long id, ReportStatus expectedStatus, ReportStatus targetStatus) {
        Objects.requireNonNull(expectedStatus, "expectedStatus");
        Objects.requireNonNull(targetStatus, "targetStatus");
        return jdbc.update(UPDATE_STATUS, statement -> {
            statement.setString(1, targetStatus.name());
            statement.setLong(2, id);
            statement.setString(3, expectedStatus.name());
        }) == 1;
    }

    /** Moderates a pending report; moderator authorization and rejection-reason validation belong to the service. */
    public boolean moderate(long id, ModerationStatus decision, String reason, long moderatorId) {
        Objects.requireNonNull(decision, "decision");
        if (decision != ModerationStatus.APPROVED && decision != ModerationStatus.REJECTED) {
            throw new IllegalArgumentException("La décision doit être APPROVED ou REJECTED.");
        }

        return jdbc.update(MODERATE, statement -> {
            statement.setString(1, decision.name());
            setNullableString(statement, 2, decision == ModerationStatus.REJECTED ? reason : null);
            statement.setLong(3, moderatorId);
            statement.setLong(4, id);
        }) == 1;
    }

    private static long insert(Connection connection, LostFoundReport report) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(INSERT, Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, report.reporterId());
            statement.setString(2, report.reportType().name());
            setNullableString(statement, 3, report.animalName());
            statement.setString(4, report.speciesCode());
            statement.setString(5, report.breedCode());
            statement.setString(6, report.description());
            setNullableString(statement, 7, report.photoPath());
            statement.setDate(8, Date.valueOf(report.eventDate()));
            statement.setString(9, report.location());
            statement.setString(10, report.contactPhone());
            statement.setString(11, report.status().name());
            if (statement.executeUpdate() != 1) {
                throw new SQLException("L'insertion du signalement n'a pas créé exactement une ligne.");
            }
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("MySQL n'a pas retourné l'id généré pour le signalement.");
                }
                long id = keys.getLong(1);
                if (keys.wasNull()) {
                    throw new SQLException("MySQL a retourné un id de signalement nul.");
                }
                return id;
            }
        }
    }

    private static Optional<LostFoundReport> findById(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(FIND_BY_ID)) {
            statement.setLong(1, id);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? Optional.of(map(resultSet)) : Optional.empty();
            }
        }
    }

    private static LostFoundReport map(ResultSet resultSet) throws SQLException {
        long id = resultSet.getLong("id");
        if (resultSet.wasNull()) throw new SQLException("La ligne lost_found_reports contient un id nul.");
        long reporterId = resultSet.getLong("reporter_id");
        if (resultSet.wasNull()) throw new SQLException("La ligne lost_found_reports contient un reporter_id nul.");
        long rawModeratorId = resultSet.getLong("moderated_by");
        Long moderatedBy = resultSet.wasNull() ? null : rawModeratorId;

        Date eventDate = resultSet.getDate("event_date");
        Timestamp moderatedAt = resultSet.getTimestamp("moderated_at");
        Timestamp createdAt = resultSet.getTimestamp("created_at");
        Timestamp updatedAt = resultSet.getTimestamp("updated_at");
        if (eventDate == null) throw new SQLException("La ligne lost_found_reports contient un event_date nul.");
        if (createdAt == null || updatedAt == null) {
            throw new SQLException("La ligne lost_found_reports contient un timestamp obligatoire nul.");
        }

        try {
            return new LostFoundReport(id, reporterId,
                    ReportType.valueOf(resultSet.getString("report_type")), resultSet.getString("animal_name"),
                    resultSet.getString("species_code"), resultSet.getString("breed_code"),
                    resultSet.getString("description"), resultSet.getString("photo_path"),
                    eventDate.toLocalDate(), resultSet.getString("location"), resultSet.getString("contact_phone"),
                    ReportStatus.valueOf(resultSet.getString("status")),
                    ModerationStatus.valueOf(resultSet.getString("moderation_status")),
                    resultSet.getString("moderation_reason"), moderatedBy,
                    moderatedAt == null ? null : moderatedAt.toLocalDateTime(),
                    createdAt.toLocalDateTime(), updatedAt.toLocalDateTime());
        } catch (NullPointerException | IllegalArgumentException | com.pawcare.exception.ValidationException ex) {
            throw new SQLException("La ligne lost_found_reports ne respecte pas les champs obligatoires.", ex);
        }
    }

    private static void setNullableString(PreparedStatement statement, int index, String value) throws SQLException {
        if (value == null) statement.setNull(index, Types.VARCHAR);
        else statement.setString(index, value);
    }
}
