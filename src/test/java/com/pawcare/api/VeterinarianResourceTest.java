package com.pawcare.api;

import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ApiException;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.UserRole;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** JDBC proxy tests; no live MySQL access. */
class VeterinarianResourceTest {
    @Test
    void patientLookupRequiresVetRoleAndUsesOnlyAuthenticatedVetId() {
        List<String> sql = new ArrayList<>();
        List<List<Object>> bindings = new ArrayList<>();
        VeterinarianResource resource = new VeterinarianResource(new JdbcExecutor(() -> connection(sql, bindings)));

        assertEquals(403, assertThrows(ApiException.class,
                () -> resource.listMyPatients(request(5, UserRole.OWNER))).getStatus());
        assertTrue(sql.isEmpty());
        assertTrue(resource.listMyPatients(request(19, UserRole.VETERINARIAN)).isEmpty());

        assertTrue(sql.get(0).contains("appointments ap"));
        assertTrue(sql.get(0).contains("medical_records mr"));
        assertEquals(List.of(19L, 19L, 19L), new ArrayList<>(bindings.get(0)));
        assertFalse(sql.get(0).contains("owner_id = ?"));
    }

    @Test
    void availableDirectoryDoesNotReturnPrivateProfileFields() {
        assertEquals(List.of("id", "specialty", "clinicAddress"),
                java.util.Arrays.stream(VeterinarianResource.AvailableVeterinarianResponse.class.getRecordComponents())
                        .map(java.lang.reflect.RecordComponent::getName).toList());
        assertTrue(VeterinarianResource.class.isAnnotationPresent(jakarta.ws.rs.Path.class));
    }

    private static HttpServletRequest request(long id, UserRole role) {
        return proxy(HttpServletRequest.class, (method, args) -> method.equals("getAttribute")
                && AuthFilter.AUTHENTICATED_USER_ATTR.equals(args[0]) ? new AuthenticatedUser(id, role) : null);
    }

    private static Connection connection(List<String> sql, List<List<Object>> bindings) {
        return proxy(Connection.class, (method, args) -> {
            if (method.equals("prepareStatement")) {
                String query = (String) args[0];
                sql.add(query);
                List<Object> values = new ArrayList<>();
                bindings.add(values);
                return proxy(PreparedStatement.class, (m, a) -> {
                    if (m.startsWith("set")) {
                        int index = (Integer) a[0];
                        while (values.size() < index) values.add(null);
                        values.set(index - 1, a.length > 1 ? a[1] : null);
                        return null;
                    }
                    if (m.equals("executeQuery")) return proxy(ResultSet.class, (rm, ra) ->
                            rm.equals("next") ? false : primitiveDefault(rm));
                    return primitiveDefault(m);
                });
            }
            if (method.equals("getAutoCommit")) return true;
            return primitiveDefault(method);
        });
    }

    @FunctionalInterface private interface Call { Object invoke(String method, Object[] args) throws Throwable; }
    @SuppressWarnings("unchecked") private static <T> T proxy(Class<T> type, Call call) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (p, m, a) -> call.invoke(m.getName(), a == null ? new Object[0] : a));
    }
    private static Object primitiveDefault(String method) {
        return switch (method) { case "close", "setAutoCommit", "commit", "rollback" -> null;
            case "getAutoCommit", "next", "wasNull" -> false; case "getLong", "getInt" -> 0L; default -> null; };
    }
}
