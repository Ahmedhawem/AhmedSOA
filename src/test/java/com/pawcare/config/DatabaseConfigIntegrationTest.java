package com.pawcare.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Opt-in, read-only check of the same Connector/J dependency packaged in the WAR. */
class DatabaseConfigIntegrationTest {

    @Test
    @EnabledIfEnvironmentVariable(named = "PAWCARE_JDBC_INTEGRATION_TEST", matches = "true")
    void configuredConnectorAuthenticatesToPawcareAndSelectsTheExpectedSchema() throws SQLException {
        AppConfig config = AppConfig.fromEnvironment();
        DatabaseConfig database = new DatabaseConfig(config);
        assertEquals("localhost:3306/pawcare", DatabaseConfig.safeJdbcTarget(config.getDbUrl()));

        try (Connection connection = database.openConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT DATABASE(), CURRENT_USER(), @@port");
             ResultSet result = statement.executeQuery()) {
            assertTrue(result.next());
            assertEquals("pawcare", result.getString(1));
            assertTrue(result.getString(2).startsWith(config.getDbUser() + "@"));
            assertEquals(3306, result.getInt(3));
            assertFalse(result.next());
        }
    }
}
