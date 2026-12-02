package com.pawcare.api;

import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ApiException;
import com.pawcare.exception.ConflictException;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.UserRole;
import com.pawcare.service.AdminService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Admin endpoint tests using JDBC proxies; they do not connect to MySQL. */
class AdminResourceTest {
    @Test
    void nonAdminCannotListOrModerate() {
        FakeDb db = new FakeDb();
        AdminResource resource = resource(db);

        assertEquals(403, assertThrows(ApiException.class,
                () -> resource.listUsers(request(8, UserRole.OWNER))).getStatus());
        assertEquals(403, assertThrows(ApiException.class,
                () -> resource.moderateLostFound(request(8, UserRole.VETERINARIAN), 4,
                        new AdminResource.ModerationRequest("APPROVED", null))).getStatus());
        assertEquals(403, assertThrows(ApiException.class,
                () -> resource.listPendingAdoptions(request(8, UserRole.OWNER))).getStatus());
        assertEquals(403, assertThrows(ApiException.class,
                () -> resource.moderateAdoption(request(8, UserRole.OWNER), 4,
                        new AdminResource.ModerationRequest("APPROVED", null))).getStatus());
        assertTrue(db.sql.isEmpty());
    }

    @Test
    void adminListsSupportedDataUsingSafeResponseDtosAndPendingQuery() {
        FakeDb db = new FakeDb();
        AdminResource resource = resource(db);

        assertTrue(resource.listUsers(request(1, UserRole.ADMIN)).isEmpty());
        assertTrue(resource.listVeterinarianProfiles(request(1, UserRole.ADMIN)).isEmpty());
        assertTrue(resource.listPendingLostFound(request(1, UserRole.ADMIN)).isEmpty());
        assertTrue(resource.listPendingAdoptions(request(1, UserRole.ADMIN)).isEmpty());

        assertTrue(db.sql.stream().anyMatch(sql -> sql.contains("FROM users ORDER BY id")));
        assertTrue(db.sql.stream().anyMatch(sql -> sql.contains("FROM veterinarian_profiles ORDER BY user_id")));
        assertTrue(db.sql.stream().anyMatch(sql -> sql.contains("moderation_status = 'PENDING_REVIEW'")));
        assertTrue(db.sql.stream().anyMatch(sql -> sql.contains("FROM adoption_listings")
                && sql.contains("moderation_status = 'PENDING_REVIEW'")));
        assertFalse(List.of(AdminResource.UserResponse.class.getRecordComponents()).stream()
                .anyMatch(component -> component.getName().toLowerCase().contains("password")));
        assertFalse(List.of(AdminResource.UserResponse.class.getRecordComponents()).stream()
                .anyMatch(component -> component.getName().equals("phone")));
    }

    @Test
    void adminCannotDeactivateTheirOwnAccountAndDtoDoesNotAcceptActorIdentity() {
        FakeDb db = new FakeDb();
        AdminResource resource = resource(db);

        ApiException conflict = assertThrows(ApiException.class, () -> resource.setUserStatus(
                request(1, UserRole.ADMIN), 1, new AdminResource.UserStatusRequest(false)));

        assertEquals(409, conflict.getStatus());
        assertTrue(db.sql.isEmpty());
        assertEquals(List.of("active"), java.util.Arrays.stream(AdminResource.UserStatusRequest.class
                .getRecordComponents()).map(java.lang.reflect.RecordComponent::getName).toList());
    }

    @Test
    void emptyStatusBodyIsRejected() {
        AdminResource resource = resource(new FakeDb());

        assertEquals(400, assertThrows(ApiException.class,
                () -> resource.setUserStatus(request(1, UserRole.ADMIN), 2,
                        new AdminResource.UserStatusRequest(null))).getStatus());
    }

    @Test
    void veterinarianCreateAndProfileUpdateAreAdminOnlyAndAcceptNoActorOrRole() {
        FakeDb db = new FakeDb();
        AdminResource resource = resource(db);
        var create = new AdminResource.CreateVeterinarianRequest("A", "B", "vet@example.test", "secret",
                null, "LIC-1", "General", null);
        var profile = new AdminResource.VeterinarianProfileRequest("LIC-1", "General", null, true);

        assertEquals(403, assertThrows(ApiException.class,
                () -> resource.createVeterinarian(request(8, UserRole.OWNER), create)).getStatus());
        assertEquals(403, assertThrows(ApiException.class,
                () -> resource.updateVeterinarian(request(8, UserRole.VETERINARIAN), 8, profile)).getStatus());
        assertTrue(db.sql.isEmpty());
        assertFalse(java.util.Arrays.stream(AdminResource.CreateVeterinarianRequest.class.getRecordComponents())
                .anyMatch(component -> component.getName().equalsIgnoreCase("role")
                        || component.getName().toLowerCase().contains("adminid")));
    }

    @Test
    void veterinarianCreationRejectsInvalidInputBeforeOpeningDatabase() {
        AdminResource resource = resource(new FakeDb());
        assertEquals(400, assertThrows(ApiException.class, () -> resource.createVeterinarian(
                request(1, UserRole.ADMIN), new AdminResource.CreateVeterinarianRequest("", "", "bad", " ",
                        null, "", "", null))).getStatus());
    }

    @Test
    void adminServiceSelfDeactivationRuleIsExplicitAndPrecedesDatabaseAccess() {
        JdbcExecutor jdbc = new JdbcExecutor(() -> { throw new java.sql.SQLException("unexpected DB access"); });
        AdminService service = new AdminService(jdbc);

        assertThrows(ConflictException.class, () -> service.setUserActive(3, 3, false));
    }

    private static AdminResource resource(FakeDb db) {
        return new AdminResource(new AdminService(new JdbcExecutor(db::connection)));
    }

    private static HttpServletRequest request(long id, UserRole role) {
        return proxy(HttpServletRequest.class, (method, args) -> {
            if (method.equals("getAttribute") && AuthFilter.AUTHENTICATED_USER_ATTR.equals(args[0]))
                return new AuthenticatedUser(id, role);
            return defaultValue(returnType(method));
        });
    }

    private static final class FakeDb {
        final List<String> sql = new ArrayList<>();

        Connection connection() {
            return proxy(Connection.class, (method, args) -> {
                if (method.equals("prepareStatement")) {
                    String query = (String) args[0]; sql.add(query);
                    return proxy(PreparedStatement.class, (statementMethod, statementArgs) -> {
                        if (statementMethod.equals("executeQuery")) return emptyResultSet();
                        return defaultValue(returnType(statementMethod));
                    });
                }
                return defaultValue(returnType(method));
            });
        }
    }

    private static ResultSet emptyResultSet() {
        return proxy(ResultSet.class, (method, args) -> method.equals("next") ? false
                : defaultValue(returnType(method)));
    }

    @FunctionalInterface private interface Invocation { Object invoke(String method, Object[] args) throws Throwable; }
    @SuppressWarnings("unchecked") private static <T> T proxy(Class<T> type, Invocation invocation) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> invocation.invoke(method.getName(), args == null ? new Object[0] : args));
    }
    private static Class<?> returnType(java.lang.reflect.Method method) { return returnType(method.getName()); }
    private static Class<?> returnType(String method) {
        return switch (method) { case "next", "wasNull", "getBoolean", "getAutoCommit" -> boolean.class;
            case "getLong" -> long.class; case "getInt", "executeUpdate" -> int.class; default -> Object.class; };
    }
    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false; if (type == long.class) return 0L; if (type == int.class) return 0;
        return null;
    }
}
