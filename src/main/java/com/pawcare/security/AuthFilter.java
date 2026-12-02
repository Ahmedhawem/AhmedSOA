package com.pawcare.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pawcare.config.DatabaseConfig;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.dao.UserDao;
import com.pawcare.exception.DataAccessException;
import com.pawcare.exception.ApiException;
import com.pawcare.model.ErrorResponse;
import com.pawcare.model.User;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Filtre Servlet (Servlet 6.0) appliqué sur /api/* et /ws/*.
 * Extrait et valide le jeton Bearer, revalide le compte et son rôle actuel en base
 * pour les routes REST, puis injecte l'AuthenticatedUser dans la requête.
 * Les routes publiques passent sans authentification.
 */
public class AuthFilter implements Filter {

    private static final Logger LOGGER = Logger.getLogger(AuthFilter.class.getName());
    private static final String AUTH_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    public static final String AUTHENTICATED_USER_ATTR = "com.pawcare.authenticatedUser";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /** Chemins REST publics, comparés exactement après le mapping /api/*. */
    private static final Set<String> PUBLIC_GET_PATHS = Set.of(
            "/health",
            "/catalog/species",
            "/adoptions",
            "/lost-found",
            "/veterinarians/available"
    );
    private static final Set<String> PUBLIC_POST_PATHS = Set.of("/auth/login", "/auth/register");

    private final TokenService tokenService;
    private final UserDao users;

    public AuthFilter() {
        this(new TokenService(), new UserDao(new JdbcExecutor(DatabaseConfig::getConnection)));
    }

    public AuthFilter(TokenService tokenService) {
        this(tokenService, new UserDao(new JdbcExecutor(DatabaseConfig::getConnection)));
    }

    public AuthFilter(TokenService tokenService, UserDao users) {
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService ne doit pas être null");
        this.users = Objects.requireNonNull(users, "users ne doit pas être null");
    }

    @Override
    public void init(FilterConfig filterConfig) throws ServletException {
        // Pas de configuration supplémentaire nécessaire
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest httpReq = (HttpServletRequest) request;
        HttpServletResponse httpResp = (HttpServletResponse) response;

        if (isPublicAccess(httpReq)) {
            chain.doFilter(request, response);
            return;
        }

        String authHeader = httpReq.getHeader(AUTH_HEADER);
        if (authHeader == null || !authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            sendUnauthorized(httpReq, httpResp,
                    "Authentification requise. En-tête Authorization: Bearer <token> attendu.");
            return;
        }

        String token = authHeader.substring(BEARER_PREFIX.length()).trim();
        AuthenticatedUser tokenIdentity;
        try {
            tokenIdentity = tokenService.verifyToken(token);
        } catch (ApiException ex) {
            sendUnauthorized(httpReq, httpResp, ex.getMessage());
            return;
        } catch (RuntimeException ex) {
            LOGGER.log(Level.SEVERE, "Erreur inattendue lors de la validation du jeton", ex);
            sendUnauthorized(httpReq, httpResp, "Erreur de validation du jeton d'authentification.");
            return;
        }

        AuthenticatedUser user = tokenIdentity;
        if ("/api".equals(httpReq.getServletPath())) {
            User current;
            try {
                current = users.findById(tokenIdentity.userId()).orElse(null);
            } catch (DataAccessException ex) {
                LOGGER.log(Level.SEVERE, "Échec de vérification du compte authentifié via MySQL.");
                sendRestError(httpResp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                        "Internal Server Error", "Une erreur interne est survenue.");
                return;
            }
            if (current == null) {
                sendRestError(httpResp, HttpServletResponse.SC_UNAUTHORIZED,
                        "Unauthorized", "Le compte authentifié n'existe plus.");
                return;
            }
            if (!current.active()) {
                sendRestError(httpResp, HttpServletResponse.SC_FORBIDDEN,
                        "Forbidden", "Le compte authentifié est désactivé.");
                return;
            }
            // The signed token identifies the account; the database is authoritative for its current role.
            user = new AuthenticatedUser(current.id(), current.role());
        }

        httpReq.setAttribute(AUTHENTICATED_USER_ATTR, user);
        chain.doFilter(request, response);
    }

    @Override
    public void destroy() {
        // Pas de ressource à libérer
    }

    private boolean isPublicAccess(HttpServletRequest req) {
        String method = req.getMethod();
        String servletPath = req.getServletPath();  // "/api" or "/ws"
        String pathInfo = req.getPathInfo();         // e.g. "/health", "/catalog/species", "/appointments"

        // Seul le document WSDL de l'endpoint rendez-vous est public.
        if ("GET".equals(method)
                && "/ws".equals(servletPath)
                && "/appointments".equals(pathInfo)
                && "wsdl".equals(req.getQueryString())) {
            return true;
        }

        if (!"/api".equals(servletPath) || pathInfo == null) {
            return false;
        }

        if ("GET".equals(method)
                && (PUBLIC_GET_PATHS.contains(pathInfo)
                || pathInfo.matches("/catalog/species/[^/]+/breeds")
                || pathInfo.matches("/adoptions/[0-9]+(?:/photo)?")
                || pathInfo.matches("/lost-found/[0-9]+(?:/photo)?"))) {
            return true;
        }
        return "POST".equals(method) && PUBLIC_POST_PATHS.contains(pathInfo);
    }

    private void sendUnauthorized(HttpServletRequest req, HttpServletResponse resp, String message) throws IOException {
        if ("/ws".equals(req.getServletPath())) {
            resp.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            resp.setCharacterEncoding("UTF-8");
            resp.setContentType("text/xml; charset=UTF-8");
            resp.getWriter().write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\">"
                    + "<soap:Body><soap:Fault><faultcode>soap:Client</faultcode><faultstring>"
                    + escapeXml(message)
                    + "</faultstring></soap:Fault></soap:Body></soap:Envelope>");
            return;
        }
        sendRestError(resp, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized", message);
    }

    private static void sendRestError(HttpServletResponse resp, int status, String error, String message)
            throws IOException {
        resp.setStatus(status);
        resp.setCharacterEncoding("UTF-8");
        resp.setContentType("application/json");
        resp.getWriter().write(OBJECT_MAPPER.writeValueAsString(ErrorResponse.of(status, error, message)));
    }

    private static String escapeXml(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    /**
     * Extrait l'utilisateur authentifié depuis les attributs de la requête.
     * À utiliser par les ressources REST et les endpoints SOAP.
     */
    public static AuthenticatedUser getAuthenticatedUser(HttpServletRequest request) {
        Object attr = request.getAttribute(AUTHENTICATED_USER_ATTR);
        if (attr instanceof AuthenticatedUser user) {
            return user;
        }
        throw ApiException.unauthorized("Utilisateur non authentifié.");
    }
}
