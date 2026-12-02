package com.pawcare.service;

import com.pawcare.exception.CatalogException;
import com.pawcare.exception.SpeciesNotFoundException;
import com.pawcare.model.BreedInfo;
import com.pawcare.model.SpeciesInfo;
import com.pawcare.model.VaccineProtocolInfo;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CatalogXmlServiceTest {

    @Test
    void shouldLoadAndValidateDefaultCatalogAndReturnAllSpecies() {
        CatalogXmlService service = new CatalogXmlService();

        List<SpeciesInfo> species = service.getAllSpecies();

        assertEquals(4, species.size());
        assertTrue(species.stream().anyMatch(s -> "DOG".equals(s.code()) && "Chien".equals(s.name())));
        assertTrue(species.stream().anyMatch(s -> "CAT".equals(s.code()) && "Chat".equals(s.name())));
        assertTrue(species.stream().anyMatch(s -> "RABBIT".equals(s.code())));
        assertTrue(species.stream().anyMatch(s -> "BIRD".equals(s.code())));
    }

    @Test
    void shouldReturnBreedsForKnownSpeciesViaXPath() {
        CatalogXmlService service = new CatalogXmlService();

        List<BreedInfo> dogBreeds = service.getBreedsBySpecies("DOG");

        assertFalse(dogBreeds.isEmpty());
        assertTrue(dogBreeds.stream()
                .anyMatch(b -> "LABRADOR".equals(b.code()) && "LARGE".equals(b.sizeCategory())));
        assertTrue(service.isValidSpeciesAndBreed("DOG", "LABRADOR"));
        assertFalse(service.isValidSpeciesAndBreed("DOG", "SIAMESE"));
    }

    @Test
    void shouldReturnVaccineProtocolsForKnownSpeciesViaXPath() {
        CatalogXmlService service = new CatalogXmlService();

        List<VaccineProtocolInfo> protocols = service.getVaccinesBySpecies("DOG");

        assertFalse(protocols.isEmpty());
        assertTrue(protocols.stream().anyMatch(p -> "RABIES".equals(p.vaccineCode()) && p.mandatory()));
        assertTrue(service.isValidVaccineForSpecies("DOG", "RABIES"));
        assertFalse(service.isValidVaccineForSpecies("BIRD", "RABIES"));
    }

    @Test
    void shouldThrowSpeciesNotFoundForUnknownOrInjectedCode() {
        CatalogXmlService service = new CatalogXmlService();

        assertThrows(SpeciesNotFoundException.class, () -> service.getBreedsBySpecies("UNKNOWN"));
        assertThrows(SpeciesNotFoundException.class, () -> service.getBreedsBySpecies(""));
        assertThrows(SpeciesNotFoundException.class, () -> service.getBreedsBySpecies(null));
        assertThrows(SpeciesNotFoundException.class, () -> service.getBreedsBySpecies("DOG' or '1'='1"));
        assertFalse(service.speciesExists("DOG' or '1'='1"));
    }

    @Test
    void shouldFailWhenXsdEnumerationIsViolated() {
        assertThrows(CatalogException.class, () ->
                new CatalogXmlService("invalid-size-catalog.xml", CatalogXmlService.DEFAULT_XSD_RESOURCE));
    }

    @Test
    void shouldFailWhenXsdUniquenessConstraintIsViolated() {
        assertThrows(CatalogException.class, () ->
                new CatalogXmlService("duplicate-species-catalog.xml", CatalogXmlService.DEFAULT_XSD_RESOURCE));
    }

    @Test
    void shouldFailWhenXmlIsMalformed() {
        assertThrows(CatalogException.class, () ->
                new CatalogXmlService("malformed-catalog.xml", CatalogXmlService.DEFAULT_XSD_RESOURCE));
    }

    @Test
    void shouldFailWhenResourceIsMissing() {
        assertThrows(CatalogException.class, () ->
                new CatalogXmlService("missing-catalog.xml", CatalogXmlService.DEFAULT_XSD_RESOURCE));
        assertThrows(CatalogException.class, () ->
                new CatalogXmlService(CatalogXmlService.DEFAULT_XML_RESOURCE, "missing-catalog.xsd"));
    }
}
