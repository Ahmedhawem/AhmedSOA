package com.pawcare.config;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Fabrique de connexions JDBC vers MySQL 8.
 * Les appelants doivent fermer chaque Connection via try-with-resources.
 */
public final class DatabaseConfig {

    private static final Logger LOGGER = Logger.getLogger(DatabaseConfig.class.getName());
    private static final String MYSQL_DRIVER_CLASS = "com.mysql.cj.jdbc.Driver";

    static {
        try {
            Class.forName(MYSQL_DRIVER_CLASS);
        } catch (ClassNotFoundException ex) {
            throw new IllegalStateException("Driver JDBC MySQL introuvable : " + MYSQL_DRIVER_CLASS, ex);
        }
    }

    private static final class DefaultInstanceHolder {
        private static final DatabaseConfig INSTANCE = new DatabaseConfig(AppConfig.getInstance());
    }

    private final AppConfig config;

    public DatabaseConfig(AppConfig config) {
        this.config = Objects.requireNonNull(config, "config ne doit pas être null");
    }

    /**
     * Ouvre une nouvelle connexion JDBC avec la configuration active.
     * L'appelant est responsable de sa fermeture (try-with-resources).
     */
    public Connection openConnection() throws SQLException {
        try {
            return DriverManager.getConnection(
                    config.getDbUrl(),
                    config.getDbUser(),
                    config.getDbPassword());
        } catch (SQLException ex) {
            logConnectionFailure(ex, safeJdbcTarget(config.getDbUrl()));
            throw ex;
        }
    }

    /** Logs diagnostic metadata only; JDBC messages may contain connection details. */
    static void logConnectionFailure(SQLException exception, String safeTarget) {
        Throwable cause = exception.getCause();
        String message = "Échec d'ouverture de la connexion JDBC MySQL; type="
                + exception.getClass().getName()
                + ", SQLState=" + (exception.getSQLState() == null ? "unknown" : exception.getSQLState())
                + ", vendorCode=" + exception.getErrorCode()
                + ", causeType=" + (cause == null ? "none" : cause.getClass().getName())
                + ", target=" + safeTarget + ".";
        LOGGER.log(Level.SEVERE, message);
    }

    /** Returns only the JDBC host, effective port, and schema; omits user info and all query options. */
    static String safeJdbcTarget(String jdbcUrl) {
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:mysql://")) return "unparsed";
        try {
            URI uri = new URI(jdbcUrl.substring("jdbc:".length()));
            String host = uri.getHost();
            if (host == null || host.isBlank()) return "unparsed";
            int port = uri.getPort() < 0 ? 3306 : uri.getPort();
            String path = uri.getPath();
            String schema = path == null || path.length() < 2 ? "(no-schema)" : path.substring(1);
            return host + ":" + port + "/" + schema;
        } catch (URISyntaxException | IllegalArgumentException ex) {
            return "unparsed";
        }
    }

    /**
     * Raccourci statique utilisant la configuration par défaut.
     */
    public static Connection getConnection() throws SQLException {
        return DefaultInstanceHolder.INSTANCE.openConnection();
    }

    /**
     * Teste l'ouverture de connexion et exécute SELECT 1, puis ferme immédiatement les ressources.
     */
    public void verifyConnection() throws SQLException {
        try (Connection connection = openConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT 1")) {
            if (!resultSet.next() || resultSet.getInt(1) != 1) {
                throw new SQLException("Réponse inattendue lors de la vérification JDBC (SELECT 1).");
            }
        }
    }

    /**
     * Vérifie si la base de données est joignable sans propager d'exception.
     */
    public static boolean testConnection() {
        try {
            DefaultInstanceHolder.INSTANCE.verifyConnection();
            return true;
        } catch (SQLException ex) {
            LOGGER.log(Level.WARNING, "Base de données indisponible.");
            return false;
        }
    }

    public static void main(String[] args) {
        AppConfig cfg = AppConfig.getInstance();
        DatabaseConfig db = new DatabaseConfig(cfg);
        try {
            db.verifyConnection();
            System.out.println("Connexion JDBC réussie.");
        } catch (SQLException ex) {
            System.err.println("Échec de connexion JDBC. Vérifiez la configuration et la disponibilité de MySQL.");
            System.exit(1);
        }
    }
}
