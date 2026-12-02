package com.pawcare.service;

import com.pawcare.api.AnimalResource;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ApiException;
import com.pawcare.exception.DataAccessException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.ValidationException;
import com.pawcare.exception.TransactionException;
import com.pawcare.model.Animal;
import com.pawcare.model.Sex;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.UserRole;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** JDBC proxy unit tests; no test in this class connects to MySQL. */
class AnimalServiceTest {
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 2, 3, 4, 5, 6);

    @Test
    void listsOnlyAuthenticatedOwnersAnimalsAndRequiresOwnerRole() {
        FakeDb db = new FakeDb();
        db.animals.put(11L, animalRow(11, 7, "Milo"));
        AnimalResource resource = resource(db);

        List<?> result = resource.list(request(7, UserRole.OWNER));

        assertEquals(1, result.size());
        assertEquals(7L, db.parameters.get(0).get(1));
        assertThrows(ApiException.class, () -> resource.list(request(7, UserRole.ADMIN)));
        assertEquals(1, db.sql.size());
    }

    @Test
    void createsAnimalAndInitialMedicalRecordInOneTransaction() {
        FakeDb db = new FakeDb();
        Animal created = service(db).create(7, "  Milo ", "DOG", "LABRADOR",
                LocalDate.of(2021, 1, 2), Sex.MALE, new BigDecimal("12.50"));

        assertEquals(101L, created.id());
        assertEquals(7L, created.ownerId());
        assertEquals("Milo", created.name());
        assertEquals(true, created.active());
        assertEquals(1, db.commits.get());
        assertEquals(0, db.rollbacks.get());
        assertEquals(1, db.medicalRows.size());
        assertTrue(db.sql.stream().anyMatch(sql -> sql.startsWith("INSERT INTO animals")));
        assertTrue(db.sql.stream().anyMatch(sql -> sql.startsWith("INSERT INTO medical_records")));
        assertEquals(7L, db.parameters.get(0).get(1));
        assertEquals("Milo", db.parameters.get(0).get(2));
        assertEquals("DOG", db.parameters.get(0).get(3));
        assertEquals("LABRADOR", db.parameters.get(0).get(4));
        assertEquals("MALE", db.parameters.get(0).get(6));
        assertEquals(1, db.connectionsClosed.get());
        assertEquals(db.statementsCreated.get(), db.statementsClosed.get());
        assertEquals(db.resultSetsCreated.get(), db.resultSetsClosed.get());
    }

    @Test
    void rollsBackAnimalWhenInitialMedicalRecordInsertFails() {
        FakeDb db = new FakeDb();
        db.failMedicalInsert = true;

        assertThrows(TransactionException.class, () -> service(db).create(7, "Milo", "DOG", "LABRADOR",
                null, Sex.UNKNOWN, null));

        assertTrue(db.animals.isEmpty());
        assertTrue(db.medicalRows.isEmpty());
        assertEquals(0, db.commits.get());
        assertEquals(1, db.rollbacks.get());
    }

    @Test
    void findAndUpdateAreOwnerScopedAndKeepOwnerAndCreationFields() {
        FakeDb db = new FakeDb();
        db.animals.put(11L, animalRow(11, 7, "Milo"));
        AnimalService service = service(db);

        assertEquals("Milo", service.findByIdForOwner(11, 7).name());
        assertThrows(EntityNotFoundException.class, () -> service.findByIdForOwner(99, 7));
        ApiException forbidden = assertThrows(ApiException.class, () -> service.findByIdForOwner(11, 8));
        assertEquals(403, forbidden.getStatus());

        Animal updated = service.update(11, 7, "Milo II", "DOG", "LABRADOR", null,
                Sex.MALE, null);
        assertEquals("Milo II", updated.name());
        assertEquals(7L, updated.ownerId());
        assertEquals(CREATED, updated.createdAt());
        assertTrue(updated.active());
        assertFalse(db.sql.stream().filter(sql -> sql.startsWith("UPDATE animals"))
                .anyMatch(sql -> sql.contains("owner_id") || sql.contains("created_at")));
    }

    @Test
    void rejectsInvalidIdsFieldsWeightAndSpeciesBreedBeforeJdbc() {
        FakeDb db = new FakeDb();
        AnimalService service = service(db);

        assertThrows(ValidationException.class, () -> service.findByOwnerId(0));
        assertThrows(ValidationException.class, () -> service.findByIdForOwner(1, 0));
        assertThrows(ValidationException.class, () -> service.create(7, " ", "DOG", "LABRADOR", null,
                Sex.MALE, null));
        assertThrows(ValidationException.class, () -> service.create(7, "Milo", "DOG", "LABRADOR", null,
                Sex.MALE, new BigDecimal("0.00")));
        assertThrows(ValidationException.class, () -> service.create(7, "Milo", "DOG", "NOT_A_BREED", null,
                Sex.MALE, null));
        assertTrue(db.sql.isEmpty());
    }

    @Test
    void resourceRejectsMissingIdentityAndNonOwnerAndDoesNotAcceptOwnerId() {
        FakeDb db = new FakeDb();
        AnimalResource resource = resource(db);
        assertThrows(ApiException.class, () -> resource.list(requestWithoutIdentity()));
        assertThrows(ApiException.class, () -> resource.list(request(7, UserRole.VETERINARIAN)));
        assertEquals(List.of("name", "speciesCode", "breedCode", "birthDate", "sex", "weightKg"),
                java.util.Arrays.stream(AnimalResource.AnimalRequest.class.getRecordComponents())
                        .map(java.lang.reflect.RecordComponent::getName).toList());
        assertTrue(db.sql.isEmpty());
    }

    @Test
    void resourceCreatesReadsAndUpdatesAuthenticatedOwnersAnimal() {
        FakeDb db = new FakeDb();
        AnimalResource resource = resource(db);
        AnimalResource.AnimalRequest request = new AnimalResource.AnimalRequest(
                "Milo", "DOG", "LABRADOR", "2021-01-02", "MALE", new BigDecimal("12.50"));

        Response createdResponse = resource.create(request(7, UserRole.OWNER), request);
        assertEquals(201, createdResponse.getStatus());
        AnimalResource.AnimalResponse created = assertInstanceOf(
                AnimalResource.AnimalResponse.class, createdResponse.getEntity());
        assertEquals(101L, created.id());
        assertEquals("2021-01-02", created.birthDate());
        assertEquals("MALE", created.sex());

        assertEquals(101L, resource.findById(request(7, UserRole.OWNER), created.id()).id());
        assertThrows(ApiException.class,
                () -> resource.findById(request(8, UserRole.OWNER), created.id()));

        AnimalResource.AnimalResponse updated = resource.update(request(7, UserRole.OWNER), created.id(),
                new AnimalResource.AnimalRequest("Milo II", "DOG", "LABRADOR", null, "MALE", null));
        assertEquals("Milo II", updated.name());
        assertTrue(db.sql.stream().anyMatch(sql -> sql.startsWith("UPDATE animals")));
    }

    private static AnimalService service(FakeDb db) {
        return new AnimalService(new JdbcExecutor(db::open), new CatalogXmlService());
    }

    private static AnimalResource resource(FakeDb db) {
        return new AnimalResource(service(db));
    }

    private static HttpServletRequest request(long userId, UserRole role) {
        return proxy(HttpServletRequest.class, (method, args) -> {
            if (method.equals("getAttribute") && AuthFilter.AUTHENTICATED_USER_ATTR.equals(args[0])) {
                return new AuthenticatedUser(userId, role);
            }
            return defaultValue(methodReturn(method));
        });
    }

    private static HttpServletRequest requestWithoutIdentity() {
        return proxy(HttpServletRequest.class, (method, args) -> defaultValue(methodReturn(method)));
    }

    private static LinkedHashMap<String, Object> animalRow(long id, long ownerId, String name) {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("id", id); row.put("owner_id", ownerId); row.put("name", name);
        row.put("species_code", "DOG"); row.put("breed_code", "LABRADOR");
        row.put("birth_date", Date.valueOf(LocalDate.of(2021, 1, 2))); row.put("sex", "MALE");
        row.put("weight_kg", new BigDecimal("12.50")); row.put("active", true);
        row.put("created_at", Timestamp.valueOf(CREATED));
        return row;
    }

    private static final class FakeDb {
        private Map<Long, LinkedHashMap<String, Object>> animals = new LinkedHashMap<>();
        private Map<Long, LinkedHashMap<String, Object>> medicalRows = new LinkedHashMap<>();
        private final List<String> sql = new ArrayList<>();
        private final List<Map<Integer, Object>> parameters = new ArrayList<>();
        private final AtomicInteger commits = new AtomicInteger();
        private final AtomicInteger rollbacks = new AtomicInteger();
        private final AtomicInteger connectionsClosed = new AtomicInteger();
        private final AtomicInteger statementsCreated = new AtomicInteger();
        private final AtomicInteger statementsClosed = new AtomicInteger();
        private final AtomicInteger resultSetsCreated = new AtomicInteger();
        private final AtomicInteger resultSetsClosed = new AtomicInteger();
        private long generatedId;
        private long medicalId;
        private Map<Long, LinkedHashMap<String, Object>> animalsAtStart;
        private Map<Long, LinkedHashMap<String, Object>> medicalAtStart;
        private boolean autoCommit = true;
        private boolean failMedicalInsert;

        private Connection open() {
            return proxy(Connection.class, (method, args) -> switch (method) {
                case "prepareStatement" -> {
                    String query = (String) args[0]; sql.add(query); statementsCreated.incrementAndGet();
                    yield statement(query);
                }
                case "createStatement" -> throw new AssertionError("PreparedStatement required");
                case "getAutoCommit" -> autoCommit;
                case "setAutoCommit" -> {
                    autoCommit = (boolean) args[0];
                    if (!autoCommit) { animalsAtStart = copy(animals); medicalAtStart = copy(medicalRows); }
                    yield null;
                }
                case "commit" -> { commits.incrementAndGet(); yield null; }
                case "rollback" -> {
                    rollbacks.incrementAndGet(); animals = copy(animalsAtStart); medicalRows = copy(medicalAtStart); yield null;
                }
                case "close" -> { connectionsClosed.incrementAndGet(); yield null; }
                default -> defaultValue(methodReturn(method));
            });
        }

        private PreparedStatement statement(String query) {
            Map<Integer, Object> bound = new LinkedHashMap<>(); parameters.add(bound);
            return proxy(PreparedStatement.class, (method, args) -> switch (method) {
                case "setLong", "setString", "setBoolean", "setDate", "setBigDecimal" -> {
                    bound.put((Integer) args[0], args[1]); yield null;
                }
                case "setNull" -> { bound.put((Integer) args[0], null); yield null; }
                case "executeQuery" -> resultSet(select(query, bound));
                case "executeUpdate" -> update(query, bound);
                case "getGeneratedKeys" -> resultSet(List.of(key(generatedId)));
                case "close" -> { statementsClosed.incrementAndGet(); yield null; }
                default -> defaultValue(methodReturn(method));
            });
        }

        private List<LinkedHashMap<String, Object>> select(String query, Map<Integer, Object> bound) {
            List<LinkedHashMap<String, Object>> found = new ArrayList<>();
            if (query.contains("FROM animals WHERE id = ?")) {
                var row = animals.get(((Number) bound.get(1)).longValue());
                if (row != null) found.add(new LinkedHashMap<>(row));
            } else if (query.contains("FROM animals WHERE owner_id = ?")) {
                animals.values().stream().filter(row -> ((Number) row.get("owner_id")).longValue()
                        == ((Number) bound.get(1)).longValue()).forEach(row -> found.add(new LinkedHashMap<>(row)));
            } else if (query.contains("FROM medical_records WHERE id = ?")) {
                var row = medicalRows.get(((Number) bound.get(1)).longValue());
                if (row != null) found.add(new LinkedHashMap<>(row));
            }
            return found;
        }

        private int update(String query, Map<Integer, Object> bound) throws SQLException {
            if (query.startsWith("INSERT INTO animals")) {
                generatedId = 101;
                var row = animalRow(generatedId, ((Number) bound.get(1)).longValue(), (String) bound.get(2));
                row.put("species_code", bound.get(3)); row.put("breed_code", bound.get(4));
                row.put("birth_date", bound.get(5)); row.put("sex", bound.get(6));
                row.put("weight_kg", bound.get(7)); row.put("active", bound.get(8));
                animals.put(generatedId, row); return 1;
            }
            if (query.startsWith("INSERT INTO medical_records")) {
                if (failMedicalInsert) throw new SQLException("planned medical insert failure");
                medicalId = 201;
                generatedId = medicalId;
                LinkedHashMap<String, Object> row = new LinkedHashMap<>();
                row.put("id", medicalId); row.put("animal_id", bound.get(1)); row.put("allergies", bound.get(2));
                row.put("chronic_conditions", bound.get(3)); row.put("blood_group", bound.get(4));
                row.put("updated_at", Timestamp.valueOf(CREATED)); medicalRows.put(medicalId, row); return 1;
            }
            if (query.startsWith("UPDATE animals")) {
                long id = ((Number) bound.get(8)).longValue(); var row = animals.get(id);
                if (row == null) return 0;
                row.put("name", bound.get(1)); row.put("species_code", bound.get(2));
                row.put("breed_code", bound.get(3)); row.put("birth_date", bound.get(4));
                row.put("sex", bound.get(5)); row.put("weight_kg", bound.get(6)); row.put("active", bound.get(7));
                return 1;
            }
            throw new AssertionError("Unexpected SQL: " + query);
        }

        private ResultSet resultSet(List<LinkedHashMap<String, Object>> rows) {
            resultSetsCreated.incrementAndGet(); AtomicInteger index = new AtomicInteger(-1);
            AtomicBoolean wasNull = new AtomicBoolean();
            return proxy(ResultSet.class, (method, args) -> switch (method) {
                case "next" -> index.incrementAndGet() < rows.size();
                case "getLong", "getString", "getDate", "getBigDecimal", "getTimestamp", "getBoolean" -> {
                    LinkedHashMap<String, Object> current = rows.get(index.get());
                    Object value = args[0] instanceof Integer column
                            ? new ArrayList<>(current.values()).get(column - 1)
                            : current.get((String) args[0]);
                    wasNull.set(value == null);
                    if (method.equals("getLong")) yield value == null ? 0L : ((Number) value).longValue();
                    if (method.equals("getBoolean")) yield Boolean.TRUE.equals(value);
                    yield value;
                }
                case "wasNull" -> wasNull.get();
                case "close" -> { resultSetsClosed.incrementAndGet(); yield null; }
                default -> defaultValue(methodReturn(method));
            });
        }

        private static LinkedHashMap<String, Object> key(long id) {
            LinkedHashMap<String, Object> row = new LinkedHashMap<>(); row.put("id", id); return row;
        }

        private static Map<Long, LinkedHashMap<String, Object>> copy(
                Map<Long, LinkedHashMap<String, Object>> source) {
            if (source == null) return new LinkedHashMap<>();
            Map<Long, LinkedHashMap<String, Object>> result = new LinkedHashMap<>();
            source.forEach((id, row) -> result.put(id, new LinkedHashMap<>(row)));
            return result;
        }
    }

    @FunctionalInterface private interface Invocation { Object call(String method, Object[] args) throws Throwable; }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Invocation invocation) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
                invocation.call(method.getName(), args == null ? new Object[0] : args));
    }

    private static Class<?> methodReturn(String name) {
        return switch (name) {
            case "getAutoCommit", "isClosed", "next", "wasNull", "getBoolean" -> boolean.class;
            case "executeUpdate", "getInt" -> int.class;
            case "getLong" -> long.class;
            default -> Object.class;
        };
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        return null;
    }
}
