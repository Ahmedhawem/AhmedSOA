package com.pawcare.dao;

import com.pawcare.exception.DataAccessException;
import com.pawcare.exception.ValidationException;
import com.pawcare.model.AdoptionListing;
import com.pawcare.model.AdoptionStatus;
import com.pawcare.model.ModerationStatus;
import com.pawcare.model.Sex;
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
class AdoptionListingDaoTest {
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 1, 2, 3, 4, 5);
    private static final LocalDateTime UPDATED = LocalDateTime.of(2026, 1, 3, 4, 5, 6);
    private static final LocalDateTime MODERATED = LocalDateTime.of(2026, 1, 4, 5, 6, 7);

    @Test
    void findByIdMapsAllFieldsEnumsAndTimestamps() {
        FakeDb db = new FakeDb();
        db.rows.put(51L, row(51, 11, 21L, "A home", "Milo", "DOG", "MIXED", 24,
                "MALE", "Friendly dog", "Tunis", "/img/milo.jpg", "AVAILABLE", "APPROVED",
                null, 99L, MODERATED, CREATED, UPDATED));

        AdoptionListing found = dao(db).findById(51).orElseThrow();

        assertEquals(new AdoptionListing(51L, 11L, 21L, "A home", "Milo", "DOG", "MIXED", 24,
                Sex.MALE, "Friendly dog", "Tunis", "/img/milo.jpg", AdoptionStatus.AVAILABLE,
                ModerationStatus.APPROVED, null, 99L, MODERATED, CREATED, UPDATED), found);
        assertEquals(51L, db.parameters.get(0).get(1));
        assertTrue(db.allPrepared);
    }

    @Test
    void mapsNullableAnimalAgePhotoAndModerationFields() {
        FakeDb db = new FakeDb();
        db.rows.put(52L, row(52, 11, null, "A home", "Milo", "DOG", "MIXED", null,
                "UNKNOWN", "Description", "Sfax", null, "AVAILABLE", "PENDING_REVIEW",
                null, null, null, CREATED, UPDATED));

        AdoptionListing found = dao(db).findById(52).orElseThrow();

        assertNull(found.animalId());
        assertNull(found.ageMonths());
        assertNull(found.photoPath());
        assertNull(found.moderationReason());
        assertNull(found.moderatedBy());
        assertNull(found.moderatedAt());
    }

    @Test
    void lookupMethodsFilterPublisherAndPublicListings() {
        FakeDb db = new FakeDb();
        db.rows.put(1L, row(1, 11, null, "A", "A", "DOG", "X", null, "MALE", "D", "Tunis",
                null, "AVAILABLE", "APPROVED", null, 90L, MODERATED, CREATED, UPDATED));
        db.rows.put(2L, row(2, 11, null, "B", "B", "CAT", "Y", null, "FEMALE", "D", "Sfax",
                null, "AVAILABLE", "PENDING_REVIEW", null, null, null, CREATED.plusDays(1), UPDATED));
        db.rows.put(3L, row(3, 12, 30L, "C", "C", "DOG", "X", null, "UNKNOWN", "D", "Tunis",
                null, "CANCELLED", "APPROVED", null, 91L, MODERATED, CREATED.plusDays(2), UPDATED));
        AdoptionListingDao dao = dao(db);

        assertEquals(2, dao.findByPublisherId(11).size());
        assertEquals(11L, db.parameters.get(0).get(1));
        List<AdoptionListing> publicListings = dao.findPublicAvailable();
        assertEquals(1, publicListings.size());
        assertEquals(1L, publicListings.get(0).id());
        assertTrue(db.sql.get(0).contains("WHERE publisher_id = ?"));
        assertTrue(db.sql.get(1).contains("moderation_status = 'APPROVED'"));
        assertTrue(db.sql.get(1).contains("adoption_status = 'AVAILABLE'"));
    }

    @Test
    void findByIdReturnsEmptyWhenAbsent() {
        assertTrue(dao(new FakeDb()).findById(900).isEmpty());
    }

    @Test
    void createReturnsGeneratedIdAndStoredDefaultsAndBindsNullableFields() {
        FakeDb db = new FakeDb();
        AdoptionListing input = new AdoptionListing(null, 11L, null, "A home", "Milo", "DOG", "MIXED",
                null, Sex.MALE, "Friendly dog", "Tunis", null, AdoptionStatus.AVAILABLE,
                ModerationStatus.PENDING_REVIEW, null, null, null, null, null);

        AdoptionListing created = dao(db).create(input);

        assertEquals(101L, created.id());
        assertEquals(11L, created.publisherId());
        assertNull(created.animalId());
        assertNull(created.ageMonths());
        assertNull(created.photoPath());
        assertEquals(AdoptionStatus.AVAILABLE, created.adoptionStatus());
        assertEquals(ModerationStatus.PENDING_REVIEW, created.moderationStatus());
        assertEquals(CREATED, created.createdAt());
        assertEquals(UPDATED, created.updatedAt());
        assertEquals(11L, db.parameters.get(0).get(1));
        assertNull(db.parameters.get(0).get(2));
        assertNull(db.parameters.get(0).get(7));
        assertNull(db.parameters.get(0).get(11));
        assertEquals(1, db.commits);
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementsClosed.get());
        assertTrue(db.resultSetsClosed.get());
        assertThrows(IllegalArgumentException.class, () -> dao(db).create(new AdoptionListing(null, 11L,
                null, "A", "M", "DOG", "X", null, Sex.MALE, "D", "Tunis", null,
                AdoptionStatus.ADOPTED, ModerationStatus.PENDING_REVIEW, null, null, null, null, null)));
    }

    @Test
    void updateContentResetsModerationAndPreservesPublisherAnimalAndAdoptionStatus() {
        FakeDb db = new FakeDb();
        db.rows.put(51L, row(51, 11, 21L, "Old title", "Milo", "DOG", "MIXED", 24,
                "MALE", "Old description", "Tunis", "/old.jpg", "AVAILABLE", "APPROVED",
                null, 99L, MODERATED, CREATED, UPDATED));
        AdoptionListing edit = new AdoptionListing(51L, 999L, 888L, "New title", "New name", "CAT", "EUROPEAN",
                36, Sex.FEMALE, "New description", "Sfax", null, AdoptionStatus.ADOPTED,
                ModerationStatus.REJECTED, "input reason", 777L, MODERATED, CREATED, UPDATED);

        AdoptionListing updated = dao(db).updateContent(edit).orElseThrow();

        assertEquals("New title", updated.title());
        assertEquals("New name", updated.animalName());
        assertEquals(11L, updated.publisherId());
        assertEquals(21L, updated.animalId());
        assertEquals(AdoptionStatus.AVAILABLE, updated.adoptionStatus());
        assertEquals(ModerationStatus.PENDING_REVIEW, updated.moderationStatus());
        assertNull(updated.moderationReason());
        assertNull(updated.moderatedBy());
        assertNull(updated.moderatedAt());
        assertEquals(CREATED, updated.createdAt());
        assertTrue(db.sql.get(0).contains("moderation_status = 'PENDING_REVIEW'"));
        assertFalse(db.sql.get(0).contains("publisher_id ="));
        assertFalse(db.sql.get(0).contains("animal_id ="));
        assertFalse(db.sql.get(0).contains("adoption_status ="));
        assertEquals(51L, db.parameters.get(0).get(10));
        assertTrue(dao(db).updateContent(new AdoptionListing(999L, 11L, null, "X", "X", "DOG", "X", null,
                Sex.UNKNOWN, "D", "Tunis", null, AdoptionStatus.AVAILABLE, ModerationStatus.PENDING_REVIEW,
                null, null, null, CREATED, UPDATED)).isEmpty());
    }

    @Test
    void closeAndModerateUseDocumentedStateConditions() {
        FakeDb db = new FakeDb();
        db.rows.put(51L, row(51, 11, null, "A", "A", "DOG", "X", null, "MALE", "D", "Tunis",
                null, "AVAILABLE", "PENDING_REVIEW", null, null, null, CREATED, UPDATED));
        AdoptionListingDao dao = dao(db);

        assertTrue(dao.close(51));
        assertEquals("CANCELLED", db.rows.get(51L).get("adoption_status"));
        assertFalse(dao.close(51));
        assertTrue(dao.moderate(51, ModerationStatus.REJECTED, "Incomplete details", 90));
        assertEquals("REJECTED", db.rows.get(51L).get("moderation_status"));
        assertEquals("Incomplete details", db.rows.get(51L).get("moderation_reason"));
        assertEquals(90L, db.rows.get(51L).get("moderated_by"));
        assertEquals(Timestamp.valueOf(MODERATED), db.rows.get(51L).get("moderated_at"));
        assertThrows(ValidationException.class,
                () -> dao.moderate(51, ModerationStatus.REJECTED, " ", 90));
        assertThrows(IllegalArgumentException.class,
                () -> dao.moderate(51, ModerationStatus.PENDING_REVIEW, null, 90));
        assertFalse(dao.moderate(51, ModerationStatus.APPROVED, null, 90));
    }

    @Test
    void jdbcErrorsAreWrappedAndResourcesAreClosed() {
        FakeDb db = new FakeDb();
        db.failQueries = true;

        DataAccessException error = assertThrows(DataAccessException.class, () -> dao(db).findById(51));

        assertEquals("Échec d'une requête JDBC.", error.getMessage());
        assertInstanceOf(SQLException.class, error.getCause());
        assertFalse(error.getMessage().contains("Old description"));
        assertTrue(db.connectionClosed.get());
        assertTrue(db.statementsClosed.get());
        assertTrue(db.resultSetsClosed.get());
    }

    private static AdoptionListingDao dao(FakeDb db) {
        return new AdoptionListingDao(new JdbcExecutor(db::connection));
    }

    private static LinkedHashMap<String, Object> row(long id, long publisherId, Long animalId,
            String title, String animalName, String speciesCode, String breedCode, Integer ageMonths,
            String sex, String description, String city, String photoPath, String adoptionStatus,
            String moderationStatus, String moderationReason, Long moderatedBy, LocalDateTime moderatedAt,
            LocalDateTime createdAt, LocalDateTime updatedAt) {
        LinkedHashMap<String, Object> values = new LinkedHashMap<>();
        values.put("id", id);
        values.put("publisher_id", publisherId);
        values.put("animal_id", animalId);
        values.put("title", title);
        values.put("animal_name", animalName);
        values.put("species_code", speciesCode);
        values.put("breed_code", breedCode);
        values.put("age_months", ageMonths);
        values.put("sex", sex);
        values.put("description", description);
        values.put("city", city);
        values.put("photo_path", photoPath);
        values.put("adoption_status", adoptionStatus);
        values.put("moderation_status", moderationStatus);
        values.put("moderation_reason", moderationReason);
        values.put("moderated_by", moderatedBy);
        values.put("moderated_at", moderatedAt == null ? null : Timestamp.valueOf(moderatedAt));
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
                case "setLong", "setInt", "setString", "setNull" -> {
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
            if (query.startsWith("INSERT INTO adoption_listings")) {
                long id = nextId++;
                rows.put(id, row(id, ((Number) p.get(1)).longValue(), (Long) p.get(2), (String) p.get(3),
                        (String) p.get(4), (String) p.get(5), (String) p.get(6), (Integer) p.get(7),
                        (String) p.get(8), (String) p.get(9), (String) p.get(10), (String) p.get(11),
                        "AVAILABLE", "PENDING_REVIEW", null, null, null, CREATED, UPDATED));
                return 1;
            }
            if (query.startsWith("UPDATE adoption_listings") && query.contains("SET title =")) {
                long id = ((Number) p.get(10)).longValue();
                LinkedHashMap<String, Object> value = rows.get(id);
                if (value == null) return 0;
                value.put("title", p.get(1)); value.put("animal_name", p.get(2));
                value.put("species_code", p.get(3)); value.put("breed_code", p.get(4));
                value.put("age_months", p.get(5)); value.put("sex", p.get(6));
                value.put("description", p.get(7)); value.put("city", p.get(8)); value.put("photo_path", p.get(9));
                value.put("moderation_status", "PENDING_REVIEW"); value.put("moderation_reason", null);
                value.put("moderated_by", null); value.put("moderated_at", null);
                return 1;
            }
            if (query.contains("SET adoption_status = 'CANCELLED'")) {
                LinkedHashMap<String, Object> value = rows.get(((Number) p.get(1)).longValue());
                if (value == null || !"AVAILABLE".equals(value.get("adoption_status"))) return 0;
                value.put("adoption_status", "CANCELLED");
                return 1;
            }
            if (query.startsWith("UPDATE adoption_listings") && query.contains("SET moderation_status =")) {
                LinkedHashMap<String, Object> value = rows.get(((Number) p.get(4)).longValue());
                if (value == null || !"PENDING_REVIEW".equals(value.get("moderation_status"))) return 0;
                value.put("moderation_status", p.get(1)); value.put("moderation_reason", p.get(2));
                value.put("moderated_by", p.get(3)); value.put("moderated_at", Timestamp.valueOf(MODERATED));
                return 1;
            }
            throw new AssertionError("Unexpected update SQL: " + query);
        }

        private List<Map<String, Object>> select(String query, Map<Integer, Object> p) {
            if (query.contains("FROM adoption_listings WHERE id = ?")) {
                Map<String, Object> match = rows.get(((Number) p.get(1)).longValue());
                return match == null ? List.of() : List.of(match);
            }
            if (query.contains("WHERE publisher_id = ?")) {
                long wanted = ((Number) p.get(1)).longValue();
                return rows.values().stream().filter(value -> ((Number) value.get("publisher_id")).longValue() == wanted)
                        .map(value -> (Map<String, Object>) value).toList();
            }
            if (query.contains("moderation_status = 'APPROVED'")) {
                return rows.values().stream()
                        .filter(value -> "APPROVED".equals(value.get("moderation_status"))
                                && "AVAILABLE".equals(value.get("adoption_status")))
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
                case "getInt" -> {
                    Object value = value(values.get(index[0]), args[0]);
                    wasNull[0] = value == null;
                    yield value == null ? 0 : ((Number) value).intValue();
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
