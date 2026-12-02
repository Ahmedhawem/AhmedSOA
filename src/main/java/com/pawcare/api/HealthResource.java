package com.pawcare.api;

import com.pawcare.config.DatabaseConfig;
import com.pawcare.exception.CatalogException;
import com.pawcare.service.CatalogXmlService;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Endpoint de diagnostic vérifiant séparément l'état réel de MySQL et du catalogue XML.
 */
@Path("/health")
@Produces(MediaType.APPLICATION_JSON)
public class HealthResource {

    private static final Logger LOGGER = Logger.getLogger(HealthResource.class.getName());

    private final BooleanSupplier dbCheck;
    private final Supplier<CatalogXmlService> catalogSupplier;

    public HealthResource() {
        this(DatabaseConfig::testConnection, CatalogXmlService::getDefaultInstance);
    }

    public HealthResource(BooleanSupplier dbCheck, Supplier<CatalogXmlService> catalogSupplier) {
        this.dbCheck = Objects.requireNonNull(dbCheck, "dbCheck ne doit pas être null");
        this.catalogSupplier = Objects.requireNonNull(catalogSupplier, "catalogSupplier ne doit pas être null");
    }

    @GET
    public Response checkHealth() {
        boolean dbUp = checkDatabase();
        XmlCheckResult xmlResult = checkXmlCatalog();

        String globalStatus;
        if (dbUp && xmlResult.up()) {
            globalStatus = "UP";
        } else if (dbUp || xmlResult.up()) {
            globalStatus = "DEGRADED";
        } else {
            globalStatus = "DOWN";
        }

        Map<String, Object> dbComponent = new LinkedHashMap<>();
        dbComponent.put("status", dbUp ? "UP" : "DOWN");
        dbComponent.put("verified", dbUp);
        dbComponent.put("message", dbUp
                ? "Connexion JDBC MySQL vérifiée."
                : "Base de données MySQL indisponible ou non vérifiée.");

        Map<String, Object> xmlComponent = new LinkedHashMap<>();
        xmlComponent.put("status", xmlResult.up() ? "UP" : "DOWN");
        xmlComponent.put("speciesCount", xmlResult.speciesCount());
        xmlComponent.put("message", xmlResult.message());

        Map<String, Object> components = new LinkedHashMap<>();
        components.put("database", dbComponent);
        components.put("xmlCatalog", xmlComponent);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", globalStatus);
        payload.put("timestamp", Instant.now().toString());
        payload.put("components", components);

        int httpStatus = "UP".equals(globalStatus)
                ? Response.Status.OK.getStatusCode()
                : Response.Status.SERVICE_UNAVAILABLE.getStatusCode();

        return Response.status(httpStatus).entity(payload).build();
    }

    private boolean checkDatabase() {
        try {
            return dbCheck.getAsBoolean();
        } catch (RuntimeException ex) {
            LOGGER.log(Level.WARNING, "Erreur inattendue lors du diagnostic MySQL", ex);
            return false;
        }
    }

    private XmlCheckResult checkXmlCatalog() {
        try {
            int speciesCount = catalogSupplier.get().getAllSpecies().size();
            return new XmlCheckResult(true, speciesCount, "Catalogue XML chargé et validé par XSD.");
        } catch (CatalogException ex) {
            LOGGER.log(Level.SEVERE, "Erreur lors du diagnostic du catalogue XML", ex);
            return new XmlCheckResult(false, 0, "Catalogue XML indisponible ou invalide.");
        }
    }

    private record XmlCheckResult(boolean up, int speciesCount, String message) {
    }
}
