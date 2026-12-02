package com.pawcare.exception;

import com.pawcare.model.ErrorResponse;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;

class RestExceptionMapperTest {

    private final RestExceptionMapper mapper = new RestExceptionMapper();

    @Test
    void shouldMapApiExceptionToJsonWithCorrectStatus() {
        ApiException ex = ApiException.forbidden("Accès interdit.");
        Response response = mapper.toResponse(ex);

        assertEquals(403, response.getStatus());
        ErrorResponse body = assertInstanceOf(ErrorResponse.class, response.getEntity());
        assertEquals(403, body.status());
        assertEquals("Forbidden", body.error());
        assertEquals("Accès interdit.", body.message());
    }

    @Test
    void shouldMapUnauthorizedApiException() {
        ApiException ex = ApiException.unauthorized("Token invalide.");
        Response response = mapper.toResponse(ex);

        assertEquals(401, response.getStatus());
        ErrorResponse body = assertInstanceOf(ErrorResponse.class, response.getEntity());
        assertEquals("Unauthorized", body.error());
    }

    @Test
    void shouldMapSpeciesNotFoundToJson404() {
        SpeciesNotFoundException ex = new SpeciesNotFoundException("UNICORN");
        Response response = mapper.toResponse(ex);

        assertEquals(404, response.getStatus());
        ErrorResponse body = assertInstanceOf(ErrorResponse.class, response.getEntity());
        assertEquals(404, body.status());
    }

    @Test
    void shouldMapCatalogExceptionToJson500WithoutInternalDetails() {
        CatalogException ex = new CatalogException("SAXParseException at /secret/path/file.xml",
                new RuntimeException("root cause"));
        Response response = mapper.toResponse(ex);

        assertEquals(500, response.getStatus());
        ErrorResponse body = assertInstanceOf(ErrorResponse.class, response.getEntity());
        assertFalse(body.message().contains("SAXParse"));
        assertFalse(body.message().contains("/secret/path"));
    }

    @Test
    void shouldMapUnknownExceptionToJson500WithoutStackTrace() {
        RuntimeException ex = new RuntimeException("NullPointerException in SomeService.java:42");
        Response response = mapper.toResponse(ex);

        assertEquals(500, response.getStatus());
        ErrorResponse body = assertInstanceOf(ErrorResponse.class, response.getEntity());
        assertEquals("Internal Server Error", body.error());
        assertFalse(body.message().contains("NullPointer"));
        assertFalse(body.message().contains("SomeService"));
    }

    @Test
    void shouldNotExposeDatabaseConnectionDetailsInApiErrors() {
        DataAccessException failure = new DataAccessException("Database operation failed",
                new SQLException("Access denied for user app-user with password private-value"));

        Response response = mapper.toResponse(failure);

        assertEquals(500, response.getStatus());
        ErrorResponse body = assertInstanceOf(ErrorResponse.class, response.getEntity());
        assertFalse(body.message().contains("app-user"));
        assertFalse(body.message().contains("private-value"));
    }

    @Test
    void shouldAlwaysIncludeTimestampInErrorResponse() {
        Response response = mapper.toResponse(ApiException.badRequest("test"));
        ErrorResponse body = assertInstanceOf(ErrorResponse.class, response.getEntity());
        assertNotNull(body.timestamp());
        assertFalse(body.timestamp().isEmpty());
    }
}
