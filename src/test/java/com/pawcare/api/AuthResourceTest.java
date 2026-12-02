package com.pawcare.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pawcare.config.AppConfig;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ApiException;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.PasswordHasher;
import com.pawcare.security.TokenService;
import com.pawcare.security.UserRole;
import com.pawcare.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AuthResourceTest {
    private static final LocalDateTime CREATED_AT = LocalDateTime.of(2026, 2, 3, 4, 5, 6);
    private static final Instant TOKEN_TIME = Instant.parse("2026-02-03T04:05:06Z");
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void ownerRegistrationCreatesOwnerAndReturnsOnlySafeUserFields() throws Exception {
        FakeDatabase database = new FakeDatabase();
        AuthResource resource = resource(database);

        Response response = resource.registerOwner(new AuthResource.OwnerRegistrationRequest(
                "  Lina ", "  Salem ", " lina@example.test ", "correct horse", "  +21655500000 "));

        assertEquals(201, response.getStatus());
        AuthResource.UserResponse body = assertInstanceOf(AuthResource.UserResponse.class, response.getEntity());
        assertEquals(101L, body.id());
        assertEquals("Lina", body.firstName());
        assertEquals("Salem", body.lastName());
        assertEquals("lina@example.test", body.email());
        assertEquals("OWNER", body.role());
        assertEquals(1, database.commits.get());

        String json = objectMapper.writeValueAsString(body);
        assertFalse(json.contains("passwordHash"));
        assertFalse(json.contains("password_hash"));
        assertFalse(json.contains("correct horse"));
        String storedHash = (String) database.rows.get(101L).get("password_hash");
        assertFalse(json.contains(storedHash));
        assertTrue(PasswordHasher.verify("correct horse", storedHash));
        assertEquals(UserRole.OWNER.name(), database.rows.get(101L).get("role"));
    }

    @Test
    void loginReturnsSignedTokenAndNeverSerializesPasswordHash() throws Exception {
        FakeDatabase database = new FakeDatabase();
        database.seedUser(12L, "Maya", "Haddad", "maya@example.test", PasswordHasher.hash("valid password"),
                null, "VETERINARIAN", true);
        TokenService tokens = tokenService();
        AuthResource resource = resource(database, tokens);

        Response response = resource.login(new AuthResource.LoginRequest("maya@example.test", "valid password"));

        assertEquals(200, response.getStatus());
        AuthResource.AuthResponse body = assertInstanceOf(AuthResource.AuthResponse.class, response.getEntity());
        assertEquals(12L, tokens.verifyToken(body.token()).userId());
        assertEquals(UserRole.VETERINARIAN, tokens.verifyToken(body.token()).role());
        assertEquals("maya@example.test", body.user().email());
        String json = objectMapper.writeValueAsString(body);
        assertFalse(json.contains("passwordHash"));
        assertFalse(json.contains("password_hash"));
        assertFalse(json.contains("$2a$"));
    }

    @Test
    void loginUsesSameUnauthorizedResponseForUnknownEmailAndWrongPassword() {
        FakeDatabase database = new FakeDatabase();
        database.seedUser(4L, "Sara", "Ali", "sara@example.test", PasswordHasher.hash("correct password"),
                null, "OWNER", true);
        AuthResource resource = resource(database);

        ApiException wrongPassword = assertThrows(ApiException.class,
                () -> resource.login(new AuthResource.LoginRequest("sara@example.test", "wrong password")));
        ApiException unknownEmail = assertThrows(ApiException.class,
                () -> resource.login(new AuthResource.LoginRequest("missing@example.test", "wrong password")));

        assertEquals(401, wrongPassword.getStatus());
        assertEquals(401, unknownEmail.getStatus());
        assertEquals(wrongPassword.getMessage(), unknownEmail.getMessage());
    }

    @Test
    void inactiveAccountCannotLoginOrReadCurrentProfile() {
        FakeDatabase database = new FakeDatabase();
        database.seedUser(5L, "Nour", "Khalil", "nour@example.test", PasswordHasher.hash("correct password"),
                null, "OWNER", false);
        AuthResource resource = resource(database);

        ApiException loginError = assertThrows(ApiException.class,
                () -> resource.login(new AuthResource.LoginRequest("nour@example.test", "correct password")));
        ApiException profileError = assertThrows(ApiException.class,
                () -> resource.me(requestWithIdentity(5L, UserRole.OWNER)));

        assertEquals(403, loginError.getStatus());
        assertEquals(403, profileError.getStatus());
    }

    @Test
    void registrationRejectsDuplicateEmailAndInvalidRequiredFields() {
        FakeDatabase database = new FakeDatabase();
        database.seedUser(7L, "Amal", "Rami", "amal@example.test", PasswordHasher.hash("password"),
                null, "OWNER", true);
        AuthResource resource = resource(database);

        ApiException duplicate = assertThrows(ApiException.class, () -> resource.registerOwner(
                new AuthResource.OwnerRegistrationRequest("Amal", "Rami", "amal@example.test", "password", null)));
        ApiException invalid = assertThrows(ApiException.class, () -> resource.registerOwner(
                new AuthResource.OwnerRegistrationRequest(" ", "Rami", "bad-email", "password", null)));

        assertEquals(409, duplicate.getStatus());
        assertEquals(400, invalid.getStatus());
        assertEquals(1, database.rows.size());
    }

    @Test
    void registrationRequestHasNoRoleFieldAndAlwaysCreatesOwner() {
        FakeDatabase database = new FakeDatabase();
        AuthResource resource = resource(database);

        Response response = resource.registerOwner(new AuthResource.OwnerRegistrationRequest(
                "Adam", "Ben", "adam@example.test", "password", null));

        assertEquals(201, response.getStatus());
        assertEquals(UserRole.OWNER.name(), database.rows.get(101L).get("role"));
        assertTrue(List.of(AuthResource.OwnerRegistrationRequest.class.getRecordComponents())
                .stream().noneMatch(component -> component.getName().equalsIgnoreCase("role")));
    }

    @Test
    void meRequiresFilterIdentityAndReturnsSafeCurrentUser() throws Exception {
        FakeDatabase database = new FakeDatabase();
        database.seedUser(9L, "Yasmin", "Belaid", "yasmin@example.test", "private-hash", "+21600000000",
                "OWNER", true);
        AuthResource resource = resource(database);

        ApiException unauthorized = assertThrows(ApiException.class, () -> resource.me(requestWithIdentity(null, null)));
        AuthResource.UserResponse current = resource.me(requestWithIdentity(9L, UserRole.OWNER));

        assertEquals(401, unauthorized.getStatus());
        assertEquals(9L, current.id());
        assertEquals("OWNER", current.role());
        String json = objectMapper.writeValueAsString(current);
        assertFalse(json.contains("private-hash"));
        assertFalse(json.contains("passwordHash"));
    }

    private static AuthResource resource(FakeDatabase database) {
        return resource(database, tokenService());
    }

    private static AuthResource resource(FakeDatabase database, TokenService tokens) {
        return new AuthResource(new AuthService(new JdbcExecutor(database::openConnection), tokens));
    }

    private static TokenService tokenService() {
        String previousSecret = System.getProperty("pawcare.auth.secret");
        String previousTtl = System.getProperty("pawcare.auth.tokenTtlMinutes");
        String previousDbUser = System.getProperty("pawcare.db.user");
        String previousDbPassword = System.getProperty("pawcare.db.password");
        System.setProperty("pawcare.auth.secret", "unit-test-signing-secret-at-least-32-bytes");
        System.setProperty("pawcare.auth.tokenTtlMinutes", "60");
        System.setProperty("pawcare.db.user", "test-user");
        System.setProperty("pawcare.db.password", "test-password");
        try {
            return new TokenService(AppConfig.fromEnvironment(), Clock.fixed(TOKEN_TIME, ZoneOffset.UTC));
        } finally {
            restoreProperty("pawcare.auth.secret", previousSecret);
            restoreProperty("pawcare.auth.tokenTtlMinutes", previousTtl);
            restoreProperty("pawcare.db.user", previousDbUser);
            restoreProperty("pawcare.db.password", previousDbPassword);
        }
    }

    private static void restoreProperty(String name, String previous) {
        if (previous == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, previous);
        }
    }

    private static HttpServletRequest requestWithIdentity(Long id, UserRole role) {
        AuthenticatedUser identity = id == null ? null : new AuthenticatedUser(id, role);
        return proxy(HttpServletRequest.class, (proxy, method, args) -> {
            if (method.getName().equals("getAttribute")
                    && AuthFilter.AUTHENTICATED_USER_ATTR.equals(args[0])) {
                return identity;
            }
            return defaultValue(method.getReturnType());
        });
    }

    private static LinkedHashMap<String, Object> row(long id, String firstName, String lastName, String email,
                                                       String passwordHash, String phone, String role, boolean active,
                                                       Timestamp createdAt) {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("first_name", firstName);
        row.put("last_name", lastName);
        row.put("email", email);
        row.put("password_hash", passwordHash);
        row.put("phone", phone);
        row.put("role", role);
        row.put("active", active);
        row.put("created_at", createdAt);
        return row;
    }

    private static final class FakeDatabase {
        private final Map<Long, LinkedHashMap<String, Object>> rows = new LinkedHashMap<>();
        private final AtomicInteger commits = new AtomicInteger();
        private final AtomicInteger rollbacks = new AtomicInteger();
        private final AtomicBoolean autoCommit = new AtomicBoolean(true);
        private long nextId = 101L;

        private void seedUser(long id, String firstName, String lastName, String email, String passwordHash,
                              String phone, String role, boolean active) {
            rows.put(id, row(id, firstName, lastName, email, passwordHash, phone, role, active,
                    Timestamp.valueOf(CREATED_AT)));
            nextId = Math.max(nextId, id + 1);
        }

        private Connection openConnection() {
            return proxy(Connection.class, (proxy, method, args) -> switch (method.getName()) {
                case "prepareStatement" -> preparedStatement((String) args[0]);
                case "createStatement" -> throw new AssertionError("Expected PreparedStatement.");
                case "getAutoCommit" -> autoCommit.get();
                case "setAutoCommit" -> { autoCommit.set((boolean) args[0]); yield null; }
                case "commit" -> { commits.incrementAndGet(); yield null; }
                case "rollback" -> { rollbacks.incrementAndGet(); yield null; }
                case "close", "isClosed" -> method.getName().equals("isClosed");
                default -> defaultValue(method.getReturnType());
            });
        }

        private PreparedStatement preparedStatement(String sql) {
            Map<Integer, Object> parameters = new LinkedHashMap<>();
            return proxy(PreparedStatement.class, (proxy, method, args) -> switch (method.getName()) {
                case "setString", "setLong", "setBoolean", "setTimestamp", "setObject" -> {
                    parameters.put((Integer) args[0], args[1]); yield null;
                }
                case "setNull" -> { parameters.put((Integer) args[0], null); yield null; }
                case "executeQuery" -> resultSet(query(sql, parameters));
                case "executeUpdate" -> insert(sql, parameters);
                case "getGeneratedKeys" -> resultSet(List.of(new LinkedHashMap<>(Map.of("id", nextId - 1))));
                case "close" -> null;
                default -> defaultValue(method.getReturnType());
            });
        }

        private List<LinkedHashMap<String, Object>> query(String sql, Map<Integer, Object> parameters) {
            List<LinkedHashMap<String, Object>> result = new ArrayList<>();
            if (sql.contains("WHERE id = ?")) {
                LinkedHashMap<String, Object> found = rows.get(((Number) parameters.get(1)).longValue());
                if (found != null) result.add(new LinkedHashMap<>(found));
            } else if (sql.contains("WHERE email = ?")) {
                String email = (String) parameters.get(1);
                for (LinkedHashMap<String, Object> row : rows.values()) {
                    if (email.equalsIgnoreCase((String) row.get("email"))) {
                        if (sql.startsWith("SELECT 1")) {
                            result.add(new LinkedHashMap<>(Map.of("1", 1)));
                            break;
                        }
                        result.add(new LinkedHashMap<>(row));
                    }
                }
            }
            return result;
        }

        private int insert(String sql, Map<Integer, Object> parameters) throws SQLException {
            if (!sql.startsWith("INSERT INTO users")) {
                throw new SQLException("Unexpected SQL in test fixture.");
            }
            long id = nextId++;
            Timestamp createdAt = parameters.containsKey(8)
                    ? (Timestamp) parameters.get(8)
                    : Timestamp.valueOf(CREATED_AT);
            rows.put(id, row(id, (String) parameters.get(1), (String) parameters.get(2),
                    (String) parameters.get(3), (String) parameters.get(4), (String) parameters.get(5),
                    (String) parameters.get(6), (boolean) parameters.get(7), createdAt));
            return 1;
        }

        private ResultSet resultSet(List<LinkedHashMap<String, Object>> resultRows) {
            AtomicInteger cursor = new AtomicInteger(-1);
            AtomicBoolean wasNull = new AtomicBoolean();
            return proxy(ResultSet.class, (proxy, method, args) -> switch (method.getName()) {
                case "next" -> cursor.incrementAndGet() < resultRows.size();
                case "getString", "getLong", "getBoolean", "getTimestamp" -> {
                    Map<String, Object> current = resultRows.get(cursor.get());
                    Object value = args[0] instanceof Integer column
                            ? new ArrayList<>(current.values()).get(column - 1)
                            : current.get((String) args[0]);
                    wasNull.set(value == null);
                    if (method.getName().equals("getLong")) yield value == null ? 0L : ((Number) value).longValue();
                    if (method.getName().equals("getBoolean")) yield value != null && (boolean) value;
                    yield value;
                }
                case "wasNull" -> wasNull.get();
                case "close" -> null;
                default -> defaultValue(method.getReturnType());
            });
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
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
