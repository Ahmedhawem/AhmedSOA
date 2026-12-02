package com.pawcare.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pawcare.exception.CatalogException;
import com.pawcare.model.BreedInfo;
import com.pawcare.model.ErrorResponse;
import com.pawcare.model.SpeciesInfo;
import com.pawcare.service.CatalogXmlService;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RestResourcesTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @SuppressWarnings("unchecked")
    void catalogResourceShouldReturnSpeciesAndSerializeJson() throws JsonProcessingException {
        CatalogXmlService xmlService = new CatalogXmlService();
        CatalogResource resource = new CatalogResource(() -> xmlService);

        Response response = resource.getSpecies();

        assertEquals(200, response.getStatus());
        List<SpeciesInfo> species = (List<SpeciesInfo>) response.getEntity();
        assertEquals(4, species.size());

        String json = objectMapper.writeValueAsString(species);
        assertTrue(json.contains("\"code\":\"DOG\""));
        assertTrue(json.contains("\"name\":\"Chien\""));
    }

    @Test
    @SuppressWarnings("unchecked")
    void catalogResourceShouldReturnBreedsForValidSpecies() throws JsonProcessingException {
        CatalogXmlService xmlService = new CatalogXmlService();
        CatalogResource resource = new CatalogResource(() -> xmlService);

        Response response = resource.getBreedsBySpecies("CAT");

        assertEquals(200, response.getStatus());
        List<BreedInfo> breeds = (List<BreedInfo>) response.getEntity();
        assertTrue(breeds.stream().anyMatch(b -> "SIAMESE".equals(b.code())));

        String json = objectMapper.writeValueAsString(breeds);
        assertTrue(json.contains("\"sizeCategory\":\"SMALL\""));
    }

    @Test
    void catalogResourceShouldReturn404ForUnknownSpecies() {
        CatalogXmlService xmlService = new CatalogXmlService();
        CatalogResource resource = new CatalogResource(() -> xmlService);

        Response response = resource.getBreedsBySpecies("DRAGON");

        assertEquals(404, response.getStatus());
        ErrorResponse error = assertInstanceOf(ErrorResponse.class, response.getEntity());
        assertEquals(404, error.status());
        assertEquals("Not Found", error.error());
        assertFalse(error.message().isBlank());
    }

    @Test
    void catalogResourceShouldReturn500WithoutInternalDetailsWhenXmlFails() {
        CatalogResource resource = new CatalogResource(() -> {
            throw new CatalogException("C:\\secret\\internal\\path\\broken.xml: SAXParseException detail");
        });

        Response speciesResponse = resource.getSpecies();
        assertEquals(500, speciesResponse.getStatus());
        ErrorResponse error = assertInstanceOf(ErrorResponse.class, speciesResponse.getEntity());
        assertEquals(500, error.status());
        assertFalse(error.message().contains("SAXParseException"));
        assertFalse(error.message().contains("broken.xml"));

        Response breedsResponse = resource.getBreedsBySpecies("DOG");
        assertEquals(500, breedsResponse.getStatus());
    }

    @Test
    @SuppressWarnings("unchecked")
    void healthResourceShouldReportDegradedWhenDatabaseIsDownAndXmlIsUp() {
        CatalogXmlService xmlService = new CatalogXmlService();
        HealthResource healthResource = new HealthResource(() -> false, () -> xmlService);

        Response response = healthResource.checkHealth();

        assertEquals(503, response.getStatus());
        Map<String, Object> body = (Map<String, Object>) response.getEntity();
        assertEquals("DEGRADED", body.get("status"));

        Map<String, Object> components = (Map<String, Object>) body.get("components");
        Map<String, Object> db = (Map<String, Object>) components.get("database");
        Map<String, Object> xml = (Map<String, Object>) components.get("xmlCatalog");

        assertEquals("DOWN", db.get("status"));
        assertEquals(false, db.get("verified"));
        assertEquals("UP", xml.get("status"));
        assertEquals(4, xml.get("speciesCount"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void healthResourceShouldReportUpWhenDatabaseAndXmlAreBothUp() {
        CatalogXmlService xmlService = new CatalogXmlService();
        HealthResource healthResource = new HealthResource(() -> true, () -> xmlService);

        Response response = healthResource.checkHealth();

        assertEquals(200, response.getStatus());
        Map<String, Object> body = (Map<String, Object>) response.getEntity();
        assertEquals("UP", body.get("status"));

        Map<String, Object> components = (Map<String, Object>) body.get("components");
        Map<String, Object> db = (Map<String, Object>) components.get("database");
        assertEquals("UP", db.get("status"));
        assertEquals(true, db.get("verified"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void healthResourceShouldReportDownWhenBothDatabaseAndXmlFail() {
        HealthResource healthResource = new HealthResource(
                () -> false,
                () -> {
                    throw new CatalogException("Erreur XML simulée");
                });

        Response response = healthResource.checkHealth();

        assertEquals(503, response.getStatus());
        Map<String, Object> body = (Map<String, Object>) response.getEntity();
        assertEquals("DOWN", body.get("status"));
        Map<String, Object> components = (Map<String, Object>) body.get("components");
        Map<String, Object> xml = (Map<String, Object>) components.get("xmlCatalog");
        assertEquals("DOWN", xml.get("status"));
        assertEquals(0, xml.get("speciesCount"));
    }
}
