package com.pawcare.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AppConfigTest {
    @Test
    void missingDatabaseCredentialsFailWithConfigurationGuidance() {
        withProperties("", "configured", () -> {
            IllegalStateException failure = assertThrows(IllegalStateException.class, AppConfig::fromEnvironment);
            assertTrue(failure.getMessage().contains("PAWCARE_DB_USER"));
            assertFalse(failure.getMessage().contains("configured"));
        });
        withProperties("pawcare_app", "", () -> {
            IllegalStateException failure = assertThrows(IllegalStateException.class, AppConfig::fromEnvironment);
            assertTrue(failure.getMessage().contains("PAWCARE_DB_PASSWORD"));
            assertFalse(failure.getMessage().contains("pawcare_app"));
        });
    }

    @Test
    void configuredDatabaseCredentialsAreLoadedWithoutChangingValues() {
        withProperties("pawcare_app", "  local password  ", () -> {
            AppConfig config = AppConfig.fromEnvironment();
            assertEquals("pawcare_app", config.getDbUser());
            assertEquals("  local password  ", config.getDbPassword());
            assertTrue(config.getDbUrl().startsWith("jdbc:mysql://"));
        });
    }

    private static void withProperties(String user, String password, Runnable test) {
        String oldUser = System.getProperty("pawcare.db.user");
        String oldPassword = System.getProperty("pawcare.db.password");
        System.setProperty("pawcare.db.user", user);
        System.setProperty("pawcare.db.password", password);
        try {
            test.run();
        } finally {
            restore("pawcare.db.user", oldUser);
            restore("pawcare.db.password", oldPassword);
        }
    }

    private static void restore(String key, String value) {
        if (value == null) System.clearProperty(key);
        else System.setProperty(key, value);
    }
}
