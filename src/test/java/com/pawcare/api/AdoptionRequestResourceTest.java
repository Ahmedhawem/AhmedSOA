package com.pawcare.api;

import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ApiException;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.UserRole;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class AdoptionRequestResourceTest {
    @Test
    void onlyOwnersCanCancelOrDecideAndRoleCheckPrecedesDatabaseAccess() {
        AdoptionRequestResource resource = new AdoptionRequestResource(
                new JdbcExecutor(() -> { throw new java.sql.SQLException("unexpected database access"); }));

        assertEquals(403, assertThrows(ApiException.class,
                () -> resource.cancel(request(UserRole.ADMIN), 6)).getStatus());
        assertEquals(403, assertThrows(ApiException.class,
                () -> resource.decide(request(UserRole.VETERINARIAN), 6,
                        new AdoptionRequestResource.DecisionBody("ACCEPT", null))).getStatus());
    }

    @Test
    void decisionDtoDoesNotAcceptActorOrApplicantIds() {
        assertArrayEquals(new String[]{"decision", "responseNote"}, Arrays.stream(
                AdoptionRequestResource.DecisionBody.class.getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName).toArray(String[]::new));
    }

    private static HttpServletRequest request(UserRole role) {
        return (HttpServletRequest) Proxy.newProxyInstance(HttpServletRequest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getAttribute")
                            && AuthFilter.AUTHENTICATED_USER_ATTR.equals(args[0]))
                        return new AuthenticatedUser(9, role);
                    Class<?> type = method.getReturnType();
                    if (type == boolean.class) return false;
                    if (type == int.class) return 0;
                    if (type == long.class) return 0L;
                    return null;
                });
    }
}
