package com.pawcare.dao;

import com.pawcare.exception.ValidationException;
import com.pawcare.model.AdoptionListing;
import com.pawcare.model.AdoptionStatus;
import com.pawcare.model.ModerationStatus;
import com.pawcare.model.Sex;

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

/** JDBC DAO for adoption listings; ownership and adoption workflow authorization belong to services. */
public final class AdoptionListingDao {
    private static final String COLUMNS = "id, publisher_id, animal_id, title, animal_name, species_code, "
            + "breed_code, age_months, sex, description, city, photo_path, adoption_status, moderation_status, "
            + "moderation_reason, moderated_by, moderated_at, created_at, updated_at";
    private static final String FIND_BY_ID = "SELECT " + COLUMNS + " FROM adoption_listings WHERE id = ?";
    private static final String FIND_BY_ID_FOR_UPDATE = FIND_BY_ID + " FOR UPDATE";
    private static final String FIND_BY_PUBLISHER_ID = "SELECT " + COLUMNS
            + " FROM adoption_listings WHERE publisher_id = ? ORDER BY created_at DESC, id";
    private static final String FIND_PUBLIC = "SELECT " + COLUMNS + " FROM adoption_listings "
            + "WHERE moderation_status = 'APPROVED' AND adoption_status = 'AVAILABLE' ORDER BY created_at DESC, id";
    private static final String FIND_PENDING_MODERATION = "SELECT " + COLUMNS + " FROM adoption_listings "
            + "WHERE moderation_status = 'PENDING_REVIEW' ORDER BY created_at, id";
    private static final String EXISTS_AVAILABLE_FOR_ANIMAL = "SELECT 1 FROM adoption_listings "
            + "WHERE animal_id = ? AND adoption_status = 'AVAILABLE' LIMIT 1";
    private static final String COMPLETE_ADOPTION = "UPDATE adoption_listings SET animal_id = ?, adoption_status = 'ADOPTED' "
            + "WHERE id = ? AND adoption_status = 'AVAILABLE' AND moderation_status = 'APPROVED'";
    private static final String UPDATE_PHOTO = """
            UPDATE adoption_listings SET photo_path = ?, moderation_status = 'PENDING_REVIEW',
                moderation_reason = NULL, moderated_by = NULL, moderated_at = NULL
            WHERE id = ? AND adoption_status = 'AVAILABLE'
            """;
    private static final String PHOTO_PATH_REFERENCED =
            "SELECT 1 FROM adoption_listings WHERE photo_path = ? LIMIT 1";
    private static final String INSERT = """
            INSERT INTO adoption_listings
                (publisher_id, animal_id, title, animal_name, species_code, breed_code, age_months,
                 sex, description, city, photo_path)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String UPDATE_CONTENT = """
            UPDATE adoption_listings
            SET title = ?, animal_name = ?, species_code = ?, breed_code = ?, age_months = ?,
                sex = ?, description = ?, city = ?, photo_path = ?,
                moderation_status = 'PENDING_REVIEW', moderation_reason = NULL,
                moderated_by = NULL, moderated_at = NULL
            WHERE id = ?
            """;
    private static final String CLOSE = """
            UPDATE adoption_listings SET adoption_status = 'CANCELLED'
            WHERE id = ? AND adoption_status = 'AVAILABLE'
            """;
    private static final String MODERATE = """
            UPDATE adoption_listings
            SET moderation_status = ?, moderation_reason = ?, moderated_by = ?, moderated_at = CURRENT_TIMESTAMP
            WHERE id = ? AND moderation_status = 'PENDING_REVIEW'
            """;

    private final JdbcExecutor jdbc;

    public AdoptionListingDao(JdbcExecutor jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    /** Returns empty when the primary key is absent. */
    public Optional<AdoptionListing> findById(long id) {
        return jdbc.queryOne(FIND_BY_ID, statement -> statement.setLong(1, id), AdoptionListingDao::map);
    }

    /** Locks and returns a listing row; this method must run inside the shared transaction. */
    public Optional<AdoptionListing> findByIdForUpdate(long id) {
        if (!jdbc.isTransactionActive()) {
            throw new IllegalStateException("findByIdForUpdate doit être appelé dans une transaction JDBC.");
        }
        return jdbc.queryOne(FIND_BY_ID_FOR_UPDATE, statement -> statement.setLong(1, id), AdoptionListingDao::map);
    }

    /** Lists the publisher's listings; publisher authorization belongs to the service. */
    public List<AdoptionListing> findByPublisherId(long publisherId) {
        return jdbc.queryList(FIND_BY_PUBLISHER_ID,
                statement -> statement.setLong(1, publisherId), AdoptionListingDao::map);
    }

    /** Lists only publicly visible listings, as required by CU-08. */
    public List<AdoptionListing> findPublicAvailable() {
        return jdbc.queryList(FIND_PUBLIC, statement -> { }, AdoptionListingDao::map);
    }

    public List<AdoptionListing> findPendingModeration() {
        return jdbc.queryList(FIND_PENDING_MODERATION, statement -> { }, AdoptionListingDao::map);
    }

    public boolean existsAvailableForAnimal(long animalId) {
        if (!jdbc.isTransactionActive()) throw new IllegalStateException("Cette vérification doit être transactionnelle.");
        return jdbc.queryOne(EXISTS_AVAILABLE_FOR_ANIMAL, statement -> statement.setLong(1, animalId), rs -> true).isPresent();
    }

    /** Marks a listing adopted and attaches a newly-created animal when necessary. */
    public boolean completeAdoption(long listingId, Long animalId) {
        return jdbc.update(COMPLETE_ADOPTION, statement -> {
            setNullableLong(statement, 1, animalId);
            statement.setLong(2, listingId);
        }) == 1;
    }

    /** Replaces an available listing photo and sends the changed listing back for review. */
    public boolean updatePhoto(long listingId, String photoPath) {
        return jdbc.update(UPDATE_PHOTO, statement -> {
            statement.setString(1, photoPath);
            statement.setLong(2, listingId);
        }) == 1;
    }

    /** Checks whether any listing still points at a stored photo before file cleanup. */
    public boolean isPhotoPathReferenced(String photoPath) {
        return jdbc.queryOne(PHOTO_PATH_REFERENCED, statement -> statement.setString(1, photoPath), rs -> true)
                .isPresent();
    }

    /** Creates an AVAILABLE listing awaiting review and reads back its generated ID and timestamps. */
    public AdoptionListing create(AdoptionListing listing) {
        Objects.requireNonNull(listing, "listing");
        if (listing.id() != null) {
            throw new IllegalArgumentException("Une nouvelle annonce ne doit pas déjà avoir un id.");
        }
        if (listing.adoptionStatus() != AdoptionStatus.AVAILABLE
                || listing.moderationStatus() != ModerationStatus.PENDING_REVIEW
                || listing.moderationReason() != null || listing.moderatedBy() != null
                || listing.moderatedAt() != null) {
            throw new IllegalArgumentException("Une nouvelle annonce doit être AVAILABLE et PENDING_REVIEW.");
        }

        return jdbc.inTransaction(connection -> {
            long id = insert(connection, listing);
            return findById(connection, id).orElseThrow(
                    () -> new SQLException("L'annonce insérée est introuvable dans la transaction."));
        });
    }

    /**
     * Changes listing content and returns it to PENDING_REVIEW. Publisher, linked animal,
     * adoption status, and database-managed timestamps are preserved.
     */
    public Optional<AdoptionListing> updateContent(AdoptionListing listing) {
        Objects.requireNonNull(listing, "listing");
        if (listing.id() == null) {
            throw new IllegalArgumentException("Une annonce doit avoir un id pour être modifiée.");
        }

        return jdbc.inTransaction(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(UPDATE_CONTENT)) {
                statement.setString(1, listing.title());
                statement.setString(2, listing.animalName());
                statement.setString(3, listing.speciesCode());
                statement.setString(4, listing.breedCode());
                setNullableInteger(statement, 5, listing.ageMonths());
                statement.setString(6, listing.sex().name());
                statement.setString(7, listing.description());
                statement.setString(8, listing.city());
                setNullableString(statement, 9, listing.photoPath());
                statement.setLong(10, listing.id());
                statement.executeUpdate();
            }
            return findById(connection, listing.id());
        });
    }

    /** Closes an AVAILABLE listing. False means absent or already not AVAILABLE. */
    public boolean close(long id) {
        return jdbc.update(CLOSE, statement -> statement.setLong(1, id)) == 1;
    }

    /** Moderates a pending listing; caller is responsible for verifying administrator authorization. */
    public boolean moderate(long id, ModerationStatus decision, String reason, long moderatorId) {
        Objects.requireNonNull(decision, "decision");
        if (decision != ModerationStatus.APPROVED && decision != ModerationStatus.REJECTED) {
            throw new IllegalArgumentException("La décision doit être APPROVED ou REJECTED.");
        }
        if (decision == ModerationStatus.REJECTED && (reason == null || reason.isBlank())) {
            throw new ValidationException("Un motif est obligatoire pour une annonce rejetée.");
        }

        return jdbc.update(MODERATE, statement -> {
            statement.setString(1, decision.name());
            setNullableString(statement, 2, decision == ModerationStatus.REJECTED ? reason : null);
            statement.setLong(3, moderatorId);
            statement.setLong(4, id);
        }) == 1;
    }

    private static long insert(Connection connection, AdoptionListing listing) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(INSERT, Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, listing.publisherId());
            setNullableLong(statement, 2, listing.animalId());
            statement.setString(3, listing.title());
            statement.setString(4, listing.animalName());
            statement.setString(5, listing.speciesCode());
            statement.setString(6, listing.breedCode());
            setNullableInteger(statement, 7, listing.ageMonths());
            statement.setString(8, listing.sex().name());
            statement.setString(9, listing.description());
            statement.setString(10, listing.city());
            setNullableString(statement, 11, listing.photoPath());
            if (statement.executeUpdate() != 1) {
                throw new SQLException("L'insertion de l'annonce n'a pas créé exactement une ligne.");
            }
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("MySQL n'a pas retourné l'id généré pour l'annonce.");
                }
                long id = keys.getLong(1);
                if (keys.wasNull()) {
                    throw new SQLException("MySQL a retourné un id d'annonce nul.");
                }
                return id;
            }
        }
    }

    private static Optional<AdoptionListing> findById(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(FIND_BY_ID)) {
            statement.setLong(1, id);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? Optional.of(map(resultSet)) : Optional.empty();
            }
        }
    }

    private static AdoptionListing map(ResultSet resultSet) throws SQLException {
        long id = resultSet.getLong("id");
        if (resultSet.wasNull()) throw new SQLException("La ligne adoption_listings contient un id nul.");
        long publisherId = resultSet.getLong("publisher_id");
        if (resultSet.wasNull()) throw new SQLException("La ligne adoption_listings contient un publisher_id nul.");
        long rawAnimalId = resultSet.getLong("animal_id");
        Long animalId = resultSet.wasNull() ? null : rawAnimalId;
        int rawAgeMonths = resultSet.getInt("age_months");
        Integer ageMonths = resultSet.wasNull() ? null : rawAgeMonths;
        long rawModeratorId = resultSet.getLong("moderated_by");
        Long moderatedBy = resultSet.wasNull() ? null : rawModeratorId;

        Timestamp moderatedAt = resultSet.getTimestamp("moderated_at");
        Timestamp createdAt = resultSet.getTimestamp("created_at");
        Timestamp updatedAt = resultSet.getTimestamp("updated_at");
        if (createdAt == null || updatedAt == null) {
            throw new SQLException("La ligne adoption_listings contient un timestamp obligatoire nul.");
        }
        try {
            return new AdoptionListing(id, publisherId, animalId, resultSet.getString("title"),
                    resultSet.getString("animal_name"), resultSet.getString("species_code"),
                    resultSet.getString("breed_code"), ageMonths,
                    Sex.valueOf(resultSet.getString("sex")), resultSet.getString("description"),
                    resultSet.getString("city"), resultSet.getString("photo_path"),
                    AdoptionStatus.valueOf(resultSet.getString("adoption_status")),
                    ModerationStatus.valueOf(resultSet.getString("moderation_status")),
                    resultSet.getString("moderation_reason"), moderatedBy,
                    moderatedAt == null ? null : moderatedAt.toLocalDateTime(),
                    createdAt.toLocalDateTime(), updatedAt.toLocalDateTime());
        } catch (ValidationException | NullPointerException | IllegalArgumentException ex) {
            throw new SQLException("La ligne adoption_listings ne respecte pas les champs obligatoires.", ex);
        }
    }

    private static void setNullableLong(PreparedStatement statement, int index, Long value) throws SQLException {
        if (value == null) statement.setNull(index, Types.BIGINT);
        else statement.setLong(index, value);
    }

    private static void setNullableInteger(PreparedStatement statement, int index, Integer value) throws SQLException {
        if (value == null) statement.setNull(index, Types.INTEGER);
        else statement.setInt(index, value);
    }

    private static void setNullableString(PreparedStatement statement, int index, String value) throws SQLException {
        if (value == null) statement.setNull(index, Types.VARCHAR);
        else statement.setString(index, value);
    }
}
