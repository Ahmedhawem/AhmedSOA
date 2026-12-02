package com.pawcare.config;

import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.sql.SQLException;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseConfigTest {

    @Test
    void connectionFailureLogsUsefulMetadataWithoutSqlMessageOrThrowable() {
        Logger logger = Logger.getLogger(DatabaseConfig.class.getName());
        Level previousLevel = logger.getLevel();
        boolean previousParentHandlers = logger.getUseParentHandlers();
        LogRecord[] captured = new LogRecord[1];
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                captured[0] = record;
            }

            @Override public void flush() { }
            @Override public void close() { }
        };
        handler.setLevel(Level.ALL);
        logger.setLevel(Level.ALL);
        logger.setUseParentHandlers(false);
        logger.addHandler(handler);

        try {
            SQLException failure = new SQLException(
                    "sensitive connection detail must not be logged", "08001", 1042, new ConnectException());

            String safeTarget = DatabaseConfig.safeJdbcTarget(
                    "jdbc:mysql://db-user:db-password@db.example:3307/pawcare?password=query-secret&useSSL=false");
            DatabaseConfig.logConnectionFailure(failure, safeTarget);

            assertNotNull(captured[0]);
            assertEquals(Level.SEVERE, captured[0].getLevel());
            assertTrue(captured[0].getMessage().contains("type=" + SQLException.class.getName()));
            assertTrue(captured[0].getMessage().contains("SQLState=08001"));
            assertTrue(captured[0].getMessage().contains("vendorCode=1042"));
            assertTrue(captured[0].getMessage().contains("causeType=" + ConnectException.class.getName()));
            assertTrue(captured[0].getMessage().contains("target=db.example:3307/pawcare"));
            assertNull(captured[0].getThrown());
            assertFalse(captured[0].getMessage().contains("sensitive connection detail"));
            assertFalse(captured[0].getMessage().contains("db-password"));
            assertFalse(captured[0].getMessage().contains("query-secret"));
            assertFalse(safeTarget.contains("db-password"));
            assertFalse(safeTarget.contains("query-secret"));
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
            logger.setUseParentHandlers(previousParentHandlers);
        }
    }
}
