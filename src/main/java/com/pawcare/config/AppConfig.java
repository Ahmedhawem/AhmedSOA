package com.pawcare.config;

import java.nio.file.Path;

/**
 * Configuration applicative centralisée de PawCare.
 * Priorité de résolution : propriété système (-D...), puis variable d'environnement.
 */
public final class AppConfig {

    private static final String DEFAULT_DB_URL =
            "jdbc:mysql://localhost:3306/pawcare?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8";
    private static final int DEFAULT_TOKEN_TTL_MINUTES = 480;

    private final String dbUrl;
    private final String dbUser;
    private final String dbPassword;
    private final String authSecret;
    private final int authTokenTtlMinutes;
    private final Path mediaDir;

    private AppConfig(
            String dbUrl,
            String dbUser,
            String dbPassword,
            String authSecret,
            int authTokenTtlMinutes,
            Path mediaDir) {
        this.dbUrl = dbUrl;
        this.dbUser = dbUser;
        this.dbPassword = dbPassword;
        this.authSecret = authSecret;
        this.authTokenTtlMinutes = authTokenTtlMinutes;
        this.mediaDir = mediaDir;
    }

    public static AppConfig getInstance() {
        return InstanceHolder.INSTANCE;
    }

    public static AppConfig fromEnvironment() {
        String defaultMediaDir = Path.of(System.getProperty("user.home", "."), "pawcare-uploads").toString();

        String dbUrl = resolveNonBlank("pawcare.db.url", "PAWCARE_DB_URL", DEFAULT_DB_URL);
        String dbUser = resolveRequired("pawcare.db.user", "PAWCARE_DB_USER");
        String dbPassword = resolveRequired("pawcare.db.password", "PAWCARE_DB_PASSWORD");
        String authSecret = resolveAuthSecret();
        int ttlMinutes = resolvePositiveInt(
                "pawcare.auth.tokenTtlMinutes",
                "PAWCARE_AUTH_TOKEN_TTL_MINUTES",
                DEFAULT_TOKEN_TTL_MINUTES);
        Path mediaDir = Path.of(resolveNonBlank("pawcare.media.dir", "PAWCARE_MEDIA_DIR", defaultMediaDir))
                .toAbsolutePath()
                .normalize();

        return new AppConfig(dbUrl, dbUser, dbPassword, authSecret, ttlMinutes, mediaDir);
    }

    private static String resolveRequired(String sysProp, String envVar) {
        String value = System.getProperty(sysProp);
        if (value == null) value = System.getenv(envVar);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Configuration MySQL manquante. Configurez " + envVar
                    + " ou -D" + sysProp + ".");
        }
        return "pawcare.db.user".equals(sysProp) ? value.strip() : value;
    }

    private static final class InstanceHolder {
        private static final AppConfig INSTANCE = fromEnvironment();
    }

    /**
     * Résout le secret HMAC sans valeur par défaut. Une propriété système vide
     * reste une valeur explicite afin de permettre au service de la rejeter.
     */
    private static String resolveAuthSecret() {
        String propertyValue = System.getProperty("pawcare.auth.secret");
        if (propertyValue != null) {
            return propertyValue;
        }
        return System.getenv("PAWCARE_AUTH_SECRET");
    }

    private static String resolveNonBlank(String sysProp, String envVar, String defaultValue) {
        String propVal = System.getProperty(sysProp);
        if (propVal != null && !propVal.isBlank()) {
            return propVal.trim();
        }
        String envVal = System.getenv(envVar);
        if (envVal != null && !envVal.isBlank()) {
            return envVal.trim();
        }
        return defaultValue;
    }

    private static int resolvePositiveInt(String sysProp, String envVar, int defaultValue) {
        String raw = resolveNonBlank(sysProp, envVar, String.valueOf(defaultValue));
        try {
            int parsed = Integer.parseInt(raw);
            if (parsed <= 0) {
                throw new IllegalArgumentException("La valeur de " + sysProp + " doit être > 0 : " + raw);
            }
            return parsed;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Valeur entière invalide pour " + sysProp + " : " + raw, ex);
        }
    }

    public String getDbUrl() {
        return dbUrl;
    }

    public String getDbUser() {
        return dbUser;
    }

    public String getDbPassword() {
        return dbPassword;
    }

    public String getAuthSecret() {
        return authSecret;
    }

    public int getAuthTokenTtlMinutes() {
        return authTokenTtlMinutes;
    }

    public Path getMediaDir() {
        return mediaDir;
    }
}
