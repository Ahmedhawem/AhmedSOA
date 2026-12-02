package com.pawcare.security;

import com.pawcare.config.AppConfig;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.dao.UserDao;
import com.pawcare.exception.ApiException;
import com.pawcare.model.ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AuthFilterTest {

    private static final Instant BASE_TIME = Instant.parse("2026-06-15T12:00:00Z");
    private TokenService tokenService;
    private AuthFilter filter;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        String previousDbUser = System.getProperty("pawcare.db.user");
        String previousDbPassword = System.getProperty("pawcare.db.password");
        System.setProperty("pawcare.auth.secret", "test-secret-at-least-16-bytes-long");
        System.setProperty("pawcare.auth.tokenTtlMinutes", "60");
        System.setProperty("pawcare.db.user", "test-user");
        System.setProperty("pawcare.db.password", "test-password");
        try {
            tokenService = new TokenService(AppConfig.fromEnvironment(),
                    Clock.fixed(BASE_TIME, ZoneOffset.UTC));
        } finally {
            System.clearProperty("pawcare.auth.secret");
            System.clearProperty("pawcare.auth.tokenTtlMinutes");
            restoreProperty("pawcare.db.user", previousDbUser);
            restoreProperty("pawcare.db.password", previousDbPassword);
        }
        filter = filterWithUser(UserRole.OWNER, true, true);
    }

    @Test
    void shouldPassPublicHealthEndpointWithoutToken() throws Exception {
        var req = stubRequest("GET", "/api", "/health", null, null);
        var resp = stubResponse();

        boolean[] chainCalled = {false};
        filter.doFilter(req, resp.response, (r, s) -> chainCalled[0] = true);

        assertTrue(chainCalled[0], "FilterChain should be invoked for public route");
    }

    @Test
    void shouldPassPublicCatalogEndpointWithoutToken() throws Exception {
        var req = stubRequest("GET", "/api", "/catalog/species", null, null);
        var resp = stubResponse();

        boolean[] chainCalled = {false};
        filter.doFilter(req, resp.response, (r, s) -> chainCalled[0] = true);

        assertTrue(chainCalled[0]);
    }

    @Test
    void activeAccountCanUseProtectedRestEndpoint() throws Exception {
        String token = tokenService.generateToken(42L, UserRole.OWNER);
        var req = stubRequest("GET", "/api", "/animals", null, "Bearer " + token);
        var resp = stubResponse();
        boolean[] chainCalled = {false};

        filter.doFilter(req, resp.response, (r, s) -> chainCalled[0] = true);

        assertTrue(chainCalled[0]);
        assertEquals(new AuthenticatedUser(42L, UserRole.OWNER),
                req.getAttribute(AuthFilter.AUTHENTICATED_USER_ATTR));
    }

    @Test
    void disabledAccountIsRejectedImmediatelyWithValidToken() throws Exception {
        filter = filterWithUser(UserRole.OWNER, false, true);
        assertTokenRejected(403, "GET", "/animals");
    }

    @Test
    void deletedAccountIsRejectedWithValidToken() throws Exception {
        filter = filterWithUser(UserRole.OWNER, true, false);
        assertTokenRejected(401, "GET", "/animals");
    }

    @Test
    void currentDatabaseRoleReplacesChangedTokenRole() throws Exception {
        filter = filterWithUser(UserRole.ADMIN, true, true);
        String token = tokenService.generateToken(42L, UserRole.OWNER);
        var req = stubRequest("GET", "/api", "/admin/users", null, "Bearer " + token);
        var resp = stubResponse();

        filter.doFilter(req, resp.response, (r, s) -> { });

        assertEquals(new AuthenticatedUser(42L, UserRole.ADMIN),
                req.getAttribute(AuthFilter.AUTHENTICATED_USER_ATTR));
    }

    @Test
    void publicEndpointDoesNotRequireDatabaseLookup() throws Exception {
        UserDao unavailableDatabase = new UserDao(new JdbcExecutor(() -> {
            throw new AssertionError("Public routes must not query users.");
        }));
        filter = new AuthFilter(tokenService, unavailableDatabase);
        assertPublic("GET", "/api", "/health", null);
    }

    @Test
    void shouldAllowPublicApprovedAdoptionAndLostFoundReadRoutesOnly() throws Exception {
        assertPublic("GET", "/api", "/adoptions", null);
        assertPublic("GET", "/api", "/adoptions/42", null);
        assertPublic("GET", "/api", "/adoptions/42/photo", null);
        assertPublic("GET", "/api", "/lost-found", null);
        assertPublic("GET", "/api", "/lost-found/42", null);
        assertPublic("GET", "/api", "/lost-found/42/photo", null);

        assertRejected("GET", "/api", "/adoptions/requests/mine", null);
        assertRejected("GET", "/api", "/lost-found/mine", null);
        assertRejected("POST", "/api", "/lost-found", null);
        assertRejected("GET", "/api", "/adoptions/not-a-number", null);
        assertRejected("GET", "/api", "/admin/users", null);
        assertRejected("PATCH", "/api", "/admin/lost-found/42/moderation", null);
    }

    @Test
    void shouldPassPublicWsdlEndpointWithoutToken() throws Exception {
        var req = stubRequest("GET", "/ws", "/appointments", "wsdl", null);
        var resp = stubResponse();

        boolean[] chainCalled = {false};
        filter.doFilter(req, resp.response, (r, s) -> chainCalled[0] = true);

        assertTrue(chainCalled[0], "WSDL access should be public");
    }

    @Test
    void shouldAllowOnlyExactPublicRestPathsAndMethods() throws Exception {
        assertPublic("GET", "/api", "/catalog/species/DOG/breeds", null);
        assertPublic("GET", "/api", "/veterinarians/available", null);
        assertPublic("POST", "/api", "/auth/login", null);
        assertPublic("POST", "/api", "/auth/register", null);

        assertRejected("GET", "/api", "/health/extra", null);
        assertRejected("GET", "/api", "/healthcheck", null);
        assertRejected("POST", "/api", "/health", null);
        assertRejected("HEAD", "/api", "/health", null);
        assertRejected("GET", "/api", "/auth/login", null);
        assertRejected("POST", "/api", "/auth/login/extra", null);
        assertRejected("GET", "/api", "/catalog/species/DOG/breeds/extra", null);
        assertRejected("GET", "/api", "/veterinarians/me/patients", null);
        assertRejected("OPTIONS", "/api", "/catalog/species", null);
        assertRejected("get", "/api", "/health", null);
    }

    @Test
    void shouldAllowOnlyTheMatchingGetWsdlRequest() throws Exception {
        assertPublic("GET", "/ws", "/appointments", "wsdl");

        assertRejected("POST", "/ws", "/appointments", "wsdl");
        assertRejected("GET", "/ws", "/other", "wsdl");
        assertRejected("GET", "/ws", "/appointments", "x=wsdl");
        assertRejected("GET", "/ws", "/appointments", "wsdl&extra=true");
        assertRejected("GET", "/ws", "/appointments", "WSDL");
        assertRejected("get", "/ws", "/appointments", "wsdl");
    }

    @Test
    void shouldRejectProtectedRouteWithoutToken() throws Exception {
        var req = stubRequest("GET", "/api", "/animals", null, null);
        var resp = stubResponse();

        boolean[] chainCalled = {false};
        filter.doFilter(req, resp.response, (r, s) -> chainCalled[0] = true);

        assertFalse(chainCalled[0]);
        assertEquals(401, resp.statusCode[0]);
        ErrorResponse error = mapper.readValue(resp.writer.toString(), ErrorResponse.class);
        assertEquals(401, error.status());
    }

    @Test
    void shouldRejectProtectedRouteWithInvalidToken() throws Exception {
        var req = stubRequest("GET", "/api", "/animals", null, "Bearer invalid.token.here");
        var resp = stubResponse();

        boolean[] chainCalled = {false};
        filter.doFilter(req, resp.response, (r, s) -> chainCalled[0] = true);

        assertFalse(chainCalled[0]);
        assertEquals(401, resp.statusCode[0]);
    }

    @Test
    void shouldPassProtectedRouteWithValidToken() throws Exception {
        String token = tokenService.generateToken(42L, UserRole.OWNER);
        var req = stubRequest("GET", "/api", "/animals", null, "Bearer " + token);
        var resp = stubResponse();

        boolean[] chainCalled = {false};
        Object[] userAttr = {null};
        filter.doFilter(req, resp.response, (r, s) -> {
            chainCalled[0] = true;
            userAttr[0] = req.getAttribute(AuthFilter.AUTHENTICATED_USER_ATTR);
        });

        assertTrue(chainCalled[0]);
        assertInstanceOf(AuthenticatedUser.class, userAttr[0]);
        AuthenticatedUser user = (AuthenticatedUser) userAttr[0];
        assertEquals(42L, user.userId());
        assertEquals(UserRole.OWNER, user.role());
    }

    @Test
    void shouldRejectSoapOperationWithoutToken() throws Exception {
        var req = stubRequest("POST", "/ws", "/appointments", null, null);
        var resp = stubResponse();

        boolean[] chainCalled = {false};
        filter.doFilter(req, resp.response, (r, s) -> chainCalled[0] = true);

        assertFalse(chainCalled[0]);
        assertEquals(401, resp.statusCode[0]);
        assertTrue(resp.contentType[0].startsWith("text/xml"));
        assertTrue(resp.writer.toString().contains("<soap:Fault>"));
        assertTrue(resp.writer.toString().contains("soap:Client"));
    }

    @Test
    void shouldReturnSoapFaultForInvalidSoapBearerToken() throws Exception {
        var req = stubRequest("POST", "/ws", "/appointments", null, "Bearer invalid.token.here");
        var resp = stubResponse();

        filter.doFilter(req, resp.response, (r, s) -> fail("Metro chain must not run for an invalid token"));

        assertEquals(401, resp.statusCode[0]);
        assertTrue(resp.contentType[0].startsWith("text/xml"));
        assertTrue(resp.writer.toString().contains("<soap:Fault>"));
    }

    @Test
    void shouldNotTurnResourceExceptionIntoUnauthorizedResponse() throws Exception {
        String token = tokenService.generateToken(42L, UserRole.OWNER);
        var req = stubRequest("GET", "/api", "/animals", null, "Bearer " + token);
        var resp = stubResponse();
        ApiException resourceFailure = ApiException.forbidden("Accès refusé.");

        ApiException thrown = assertThrows(ApiException.class,
                () -> filter.doFilter(req, resp.response, (r, s) -> { throw resourceFailure; }));

        assertSame(resourceFailure, thrown);
        assertEquals(200, resp.statusCode[0]);
        assertNull(resp.contentType[0]);
    }

    private void assertPublic(String method, String servletPath, String pathInfo, String queryString)
            throws IOException, ServletException {
        var req = stubRequest(method, servletPath, pathInfo, queryString, null);
        var resp = stubResponse();
        boolean[] chainCalled = {false};

        filter.doFilter(req, resp.response, (r, s) -> chainCalled[0] = true);

        assertTrue(chainCalled[0], method + " " + pathInfo + " should be public");
    }

    private void assertRejected(String method, String servletPath, String pathInfo, String queryString)
            throws IOException, ServletException {
        var req = stubRequest(method, servletPath, pathInfo, queryString, null);
        var resp = stubResponse();
        boolean[] chainCalled = {false};

        filter.doFilter(req, resp.response, (r, s) -> chainCalled[0] = true);

        assertFalse(chainCalled[0], method + " " + pathInfo + " should require authentication");
        assertEquals(401, resp.statusCode[0]);
    }

    private void assertTokenRejected(int expectedStatus, String method, String pathInfo) throws Exception {
        String token = tokenService.generateToken(42L, UserRole.OWNER);
        var req = stubRequest(method, "/api", pathInfo, null, "Bearer " + token);
        var resp = stubResponse();
        boolean[] chainCalled = {false};

        filter.doFilter(req, resp.response, (r, s) -> chainCalled[0] = true);

        assertFalse(chainCalled[0]);
        assertEquals(expectedStatus, resp.statusCode[0]);
        ErrorResponse error = mapper.readValue(resp.writer.toString(), ErrorResponse.class);
        assertEquals(expectedStatus, error.status());
    }

    private AuthFilter filterWithUser(UserRole role, boolean active, boolean exists) {
        AtomicInteger cursor = new AtomicInteger(-1);
        ResultSet resultSet = proxy(ResultSet.class, (method, args) -> switch (method.getName()) {
            case "next" -> exists && cursor.incrementAndGet() == 0;
            case "getLong" -> 42L;
            case "wasNull" -> false;
            case "getTimestamp" -> Timestamp.valueOf(LocalDateTime.of(2026, 1, 1, 0, 0));
            case "getBoolean" -> active;
            case "getString" -> switch ((String) args[0]) {
                case "first_name" -> "Test";
                case "last_name" -> "User";
                case "email" -> "test@example.test";
                case "password_hash" -> "not-returned";
                case "role" -> role.name();
                default -> null;
            };
            default -> defaultValue(method.getReturnType());
        });
        PreparedStatement statement = proxy(PreparedStatement.class, (method, args) -> {
            if (method.getName().equals("executeQuery")) return resultSet;
            return defaultValue(method.getReturnType());
        });
        Connection connection = proxy(Connection.class, (method, args) -> {
            if (method.getName().equals("prepareStatement")) return statement;
            return defaultValue(method.getReturnType());
        });
        UserDao users = new UserDao(new JdbcExecutor(() -> connection));
        return new AuthFilter(tokenService, users);
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) System.clearProperty(key);
        else System.setProperty(key, value);
    }

    @FunctionalInterface
    private interface Invocation { Object invoke(java.lang.reflect.Method method, Object[] args) throws Throwable; }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Invocation invocation) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> invocation.invoke(method, args == null ? new Object[0] : args));
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        return null;
    }

    // --- Stubbing helpers (no Mockito, pure manual stubs) ---

    private static StubRequest stubRequest(String method, String servletPath, String pathInfo,
                                            String queryString, String authHeader) {
        return new StubRequest(method, servletPath, pathInfo, queryString, authHeader);
    }

    private static StubResponse stubResponse() throws IOException {
        return new StubResponse();
    }

    private static class StubRequest implements HttpServletRequest {
        private final String method, servletPath, pathInfo, queryString, authHeader;
        private Object userAttr;

        StubRequest(String method, String servletPath, String pathInfo, String queryString, String authHeader) {
            this.method = method;
            this.servletPath = servletPath;
            this.pathInfo = pathInfo;
            this.queryString = queryString;
            this.authHeader = authHeader;
        }

        @Override public String getMethod() { return method; }
        @Override public String getServletPath() { return servletPath; }
        @Override public String getPathInfo() { return pathInfo; }
        @Override public String getQueryString() { return queryString; }
        @Override public String getHeader(String name) {
            if ("Authorization".equalsIgnoreCase(name)) return authHeader;
            return null;
        }
        @Override public void setAttribute(String name, Object o) {
            if (AuthFilter.AUTHENTICATED_USER_ATTR.equals(name)) this.userAttr = o;
        }
        @Override public Object getAttribute(String name) {
            if (AuthFilter.AUTHENTICATED_USER_ATTR.equals(name)) return this.userAttr;
            return null;
        }

        // All other HttpServletRequest methods — throw to surface any unexpected call
        @Override public String getAuthType() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.http.Cookie[] getCookies() { throw new UnsupportedOperationException(); }
        @Override public long getDateHeader(String n) { throw new UnsupportedOperationException(); }
        @Override public java.util.Enumeration<String> getHeaders(String n) { throw new UnsupportedOperationException(); }
        @Override public java.util.Enumeration<String> getHeaderNames() { throw new UnsupportedOperationException(); }
        @Override public int getIntHeader(String n) { throw new UnsupportedOperationException(); }
        @Override public String getPathTranslated() { throw new UnsupportedOperationException(); }
        @Override public String getContextPath() { return ""; }
        @Override public String getRemoteUser() { throw new UnsupportedOperationException(); }
        @Override public boolean isUserInRole(String r) { throw new UnsupportedOperationException(); }
        @Override public java.security.Principal getUserPrincipal() { throw new UnsupportedOperationException(); }
        @Override public String getRequestedSessionId() { throw new UnsupportedOperationException(); }
        @Override public String getRequestURI() { return servletPath + (pathInfo != null ? pathInfo : ""); }
        @Override public StringBuffer getRequestURL() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.http.HttpSession getSession(boolean b) { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.http.HttpSession getSession() { throw new UnsupportedOperationException(); }
        @Override public String changeSessionId() { throw new UnsupportedOperationException(); }
        @Override public boolean isRequestedSessionIdValid() { throw new UnsupportedOperationException(); }
        @Override public boolean isRequestedSessionIdFromCookie() { throw new UnsupportedOperationException(); }
        @Override public boolean isRequestedSessionIdFromURL() { throw new UnsupportedOperationException(); }
        @Override public boolean authenticate(HttpServletResponse r) { throw new UnsupportedOperationException(); }
        @Override public void login(String u, String p) { throw new UnsupportedOperationException(); }
        @Override public void logout() { throw new UnsupportedOperationException(); }
        @Override public java.util.Collection<jakarta.servlet.http.Part> getParts() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.http.Part getPart(String n) { throw new UnsupportedOperationException(); }
        @Override public <T extends jakarta.servlet.http.HttpUpgradeHandler> T upgrade(Class<T> c) { throw new UnsupportedOperationException(); }
        @Override public void removeAttribute(String n) {}
        @Override public java.util.Enumeration<String> getAttributeNames() { throw new UnsupportedOperationException(); }
        @Override public String getCharacterEncoding() { throw new UnsupportedOperationException(); }
        @Override public void setCharacterEncoding(String e) {}
        @Override public int getContentLength() { throw new UnsupportedOperationException(); }
        @Override public long getContentLengthLong() { throw new UnsupportedOperationException(); }
        @Override public String getContentType() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.ServletInputStream getInputStream() { throw new UnsupportedOperationException(); }
        @Override public String getParameter(String n) { throw new UnsupportedOperationException(); }
        @Override public java.util.Enumeration<String> getParameterNames() { throw new UnsupportedOperationException(); }
        @Override public String[] getParameterValues(String n) { throw new UnsupportedOperationException(); }
        @Override public java.util.Map<String, String[]> getParameterMap() { throw new UnsupportedOperationException(); }
        @Override public String getProtocol() { throw new UnsupportedOperationException(); }
        @Override public String getScheme() { throw new UnsupportedOperationException(); }
        @Override public String getServerName() { throw new UnsupportedOperationException(); }
        @Override public int getServerPort() { throw new UnsupportedOperationException(); }
        @Override public java.io.BufferedReader getReader() { throw new UnsupportedOperationException(); }
        @Override public String getRemoteAddr() { throw new UnsupportedOperationException(); }
        @Override public String getRemoteHost() { throw new UnsupportedOperationException(); }
        @Override public java.util.Locale getLocale() { throw new UnsupportedOperationException(); }
        @Override public java.util.Enumeration<java.util.Locale> getLocales() { throw new UnsupportedOperationException(); }
        @Override public boolean isSecure() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.RequestDispatcher getRequestDispatcher(String p) { throw new UnsupportedOperationException(); }
        @Override public int getRemotePort() { throw new UnsupportedOperationException(); }
        @Override public String getLocalName() { throw new UnsupportedOperationException(); }
        @Override public String getLocalAddr() { throw new UnsupportedOperationException(); }
        @Override public int getLocalPort() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.ServletContext getServletContext() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.AsyncContext startAsync() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.AsyncContext startAsync(jakarta.servlet.ServletRequest r, jakarta.servlet.ServletResponse s) { throw new UnsupportedOperationException(); }
        @Override public boolean isAsyncStarted() { throw new UnsupportedOperationException(); }
        @Override public boolean isAsyncSupported() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.AsyncContext getAsyncContext() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.DispatcherType getDispatcherType() { throw new UnsupportedOperationException(); }
        @Override public String getRequestId() { throw new UnsupportedOperationException(); }
        @Override public String getProtocolRequestId() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.ServletConnection getServletConnection() { throw new UnsupportedOperationException(); }
    }

    private static class StubResponse {
        final int[] statusCode = {200};
        final StringWriter writer = new StringWriter();
        final String[] contentType = {null};
        final HttpServletResponse response;

        StubResponse() throws IOException {
            response = new StubHttpServletResponse();
        }

        private class StubHttpServletResponse implements HttpServletResponse {
            @Override public void setStatus(int sc) { statusCode[0] = sc; }
            @Override public void setContentType(String type) { contentType[0] = type; }
            @Override public void setCharacterEncoding(String charset) {}
            @Override public PrintWriter getWriter() { return new PrintWriter(writer); }
            @Override public int getStatus() { return statusCode[0]; }

            // Minimal stubs — throw on unexpected calls
            @Override public void addCookie(jakarta.servlet.http.Cookie c) {}
            @Override public boolean containsHeader(String n) { return false; }
            @Override public String encodeURL(String u) { return u; }
            @Override public String encodeRedirectURL(String u) { return u; }
            @Override public void sendError(int sc, String m) { statusCode[0] = sc; }
            @Override public void sendError(int sc) { statusCode[0] = sc; }
            @Override public void sendRedirect(String l) {}
            @Override public void setDateHeader(String n, long d) {}
            @Override public void addDateHeader(String n, long d) {}
            @Override public void setHeader(String n, String v) {}
            @Override public void addHeader(String n, String v) {}
            @Override public void setIntHeader(String n, int v) {}
            @Override public void addIntHeader(String n, int v) {}
            @Override public String getHeader(String n) { return null; }
            @Override public java.util.Collection<String> getHeaders(String n) { return java.util.List.of(); }
            @Override public java.util.Collection<String> getHeaderNames() { return java.util.List.of(); }
            @Override public String getContentType() { return contentType[0]; }
            @Override public jakarta.servlet.ServletOutputStream getOutputStream() { throw new UnsupportedOperationException(); }
            @Override public String getCharacterEncoding() { return "UTF-8"; }
            @Override public void setContentLength(int l) {}
            @Override public void setContentLengthLong(long l) {}
            @Override public void setBufferSize(int s) {}
            @Override public int getBufferSize() { return 0; }
            @Override public void flushBuffer() {}
            @Override public void resetBuffer() {}
            @Override public boolean isCommitted() { return false; }
            @Override public void reset() {}
            @Override public void setLocale(java.util.Locale l) {}
            @Override public java.util.Locale getLocale() { return java.util.Locale.getDefault(); }
        }
    }
}
