package com.pawcare.service;

import com.pawcare.config.DatabaseConfig;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.dao.UserDao;
import com.pawcare.exception.ApiException;
import com.pawcare.model.User;
import com.pawcare.security.PasswordHasher;
import com.pawcare.security.TokenService;
import com.pawcare.security.UserRole;

import java.sql.SQLException;
import java.util.Objects;
import java.util.regex.Pattern;

/** Basic login and owner account registration using the existing JDBC and security utilities. */
public final class AuthService {
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    private final UserDao users;
    private final TokenService tokens;

    public AuthService() {
        this(new JdbcExecutor(DatabaseConfig::getConnection), new TokenService());
    }

    public AuthService(JdbcExecutor jdbc, TokenService tokens) {
        Objects.requireNonNull(jdbc, "jdbc ne doit pas être null");
        this.users = new UserDao(jdbc);
        this.tokens = Objects.requireNonNull(tokens, "tokens ne doit pas être null");
    }

    public AuthResult login(String email, String password) {
        String normalizedEmail = validateEmail(email);
        requirePassword(password);

        User user = users.findByEmail(normalizedEmail)
                .orElseThrow(() -> ApiException.unauthorized("Identifiants invalides."));
        if (!user.active()) {
            throw ApiException.forbidden("Ce compte est désactivé.");
        }
        if (!PasswordHasher.verify(password, user.passwordHash())) {
            throw ApiException.unauthorized("Identifiants invalides.");
        }
        if (user.id() == null) {
            throw ApiException.internalError("L'identifiant du compte est indisponible.");
        }

        return new AuthResult(tokens.generateToken(user.id(), user.role()), user);
    }

    /** Public registration always creates an OWNER; no role is accepted from the request. */
    public User registerOwner(String firstName, String lastName, String email, String password, String phone) {
        String safeFirstName = validateRequired(firstName, "Le prénom est obligatoire.", 80);
        String safeLastName = validateRequired(lastName, "Le nom est obligatoire.", 80);
        String normalizedEmail = validateEmail(email);
        requirePassword(password);
        String safePhone = normalizeOptional(phone, 30);

        if (users.existsByEmail(normalizedEmail)) {
            throw ApiException.conflict("Cette adresse e-mail est déjà utilisée.");
        }

        User owner = new User(null, safeFirstName, safeLastName, normalizedEmail,
                PasswordHasher.hash(password), safePhone, UserRole.OWNER, true, null);
        try {
            return users.create(owner);
        } catch (RuntimeException failure) {
            // The UNIQUE email constraint is authoritative if two registrations race.
            if (hasIntegrityConstraintCause(failure)) {
                throw ApiException.conflict("Cette adresse e-mail est déjà utilisée.");
            }
            throw failure;
        }
    }

    public User getActiveUser(long userId) {
        if (userId <= 0) {
            throw ApiException.unauthorized("Identifiant utilisateur invalide.");
        }
        User user = users.findById(userId)
                .orElseThrow(() -> ApiException.unauthorized("Le compte authentifié n'existe plus."));
        if (!user.active()) {
            throw ApiException.forbidden("Ce compte est désactivé.");
        }
        return user;
    }

    private static String validateEmail(String email) {
        if (email == null) {
            throw ApiException.badRequest("Une adresse e-mail valide est obligatoire.");
        }
        String normalized = email.strip();
        if (normalized.length() > 150 || !EMAIL_PATTERN.matcher(normalized).matches()) {
            throw ApiException.badRequest("Une adresse e-mail valide est obligatoire.");
        }
        return normalized;
    }

    private static String validateRequired(String value, String message, int maxLength) {
        if (value == null || value.isBlank()) {
            throw ApiException.badRequest(message);
        }
        String normalized = value.strip();
        if (normalized.length() > maxLength) {
            throw ApiException.badRequest(message);
        }
        return normalized;
    }

    private static void requirePassword(String password) {
        if (password == null || password.isBlank()) {
            throw ApiException.badRequest("Le mot de passe est obligatoire.");
        }
    }

    private static String normalizeOptional(String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.strip();
        if (normalized.length() > maxLength) {
            throw ApiException.badRequest("Le numéro de téléphone est trop long.");
        }
        return normalized;
    }

    private static boolean hasIntegrityConstraintCause(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof SQLException sqlException
                    && sqlException.getSQLState() != null
                    && sqlException.getSQLState().startsWith("23")) {
                return true;
            }
        }
        return false;
    }

    public record AuthResult(String token, User user) {
        public AuthResult {
            Objects.requireNonNull(token, "token");
            Objects.requireNonNull(user, "user");
        }
    }
}
