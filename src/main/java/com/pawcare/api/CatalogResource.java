package com.pawcare.api;

import com.pawcare.exception.CatalogException;
import com.pawcare.exception.SpeciesNotFoundException;
import com.pawcare.model.BreedInfo;
import com.pawcare.model.ErrorResponse;
import com.pawcare.model.SpeciesInfo;
import com.pawcare.service.CatalogXmlService;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Endpoints REST en lecture seule exposant le référentiel XML (espèces et races).
 */
@Path("/catalog")
@Produces(MediaType.APPLICATION_JSON)
public class CatalogResource {

    private static final Logger LOGGER = Logger.getLogger(CatalogResource.class.getName());

    private final Supplier<CatalogXmlService> catalogSupplier;

    public CatalogResource() {
        this(CatalogXmlService::getDefaultInstance);
    }

    public CatalogResource(Supplier<CatalogXmlService> catalogSupplier) {
        this.catalogSupplier = Objects.requireNonNull(catalogSupplier, "catalogSupplier ne doit pas être null");
    }

    @GET
    @Path("/species")
    public Response getSpecies() {
        try {
            List<SpeciesInfo> species = catalogSupplier.get().getAllSpecies();
            return Response.ok(species).build();
        } catch (CatalogException ex) {
            LOGGER.log(Level.SEVERE, "Erreur lors de la lecture du catalogue XML des espèces", ex);
            return internalCatalogError();
        }
    }

    @GET
    @Path("/species/{code}/breeds")
    public Response getBreedsBySpecies(@PathParam("code") String speciesCode) {
        try {
            List<BreedInfo> breeds = catalogSupplier.get().getBreedsBySpecies(speciesCode);
            return Response.ok(breeds).build();
        } catch (SpeciesNotFoundException ex) {
            return Response.status(Response.Status.NOT_FOUND)
                    .entity(ErrorResponse.of(
                            Response.Status.NOT_FOUND.getStatusCode(),
                            "Not Found",
                            "Espèce inconnue dans le catalogue."))
                    .build();
        } catch (CatalogException ex) {
            LOGGER.log(Level.SEVERE, "Erreur lors de la lecture du catalogue XML des races", ex);
            return internalCatalogError();
        }
    }

    private static Response internalCatalogError() {
        return Response.status(Response.Status.INTERNAL_SERVER_ERROR)
                .entity(ErrorResponse.of(
                        Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(),
                        "Internal Server Error",
                        "Le référentiel XML est indisponible ou invalide."))
                .build();
    }
}
