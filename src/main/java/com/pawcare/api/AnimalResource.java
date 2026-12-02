package com.pawcare.api;

import com.pawcare.config.DatabaseConfig;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ApiException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.ValidationException;
import com.pawcare.model.Animal;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.UserRole;
import com.pawcare.service.AnimalService;
import com.pawcare.service.CatalogXmlService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** REST endpoints for the authenticated owner's animals. */
@Path("/animals")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public final class AnimalResource {
    private final AnimalService animalService;

    public AnimalResource() {
        this(new AnimalService(new JdbcExecutor(DatabaseConfig::getConnection),
                CatalogXmlService.getDefaultInstance()));
    }

    public AnimalResource(AnimalService animalService) {
        this.animalService = Objects.requireNonNull(animalService, "animalService");
    }

    @GET
    public List<AnimalResponse> list(@Context HttpServletRequest request) {
        long ownerId = requireOwner(request).userId();
        return call(() -> animalService.findByOwnerId(ownerId)).stream().map(AnimalResponse::from).toList();
    }

    @POST
    public Response create(@Context HttpServletRequest request, AnimalRequest body) {
        requireBody(body);
        long ownerId = requireOwner(request).userId();
        Animal created = call(() -> animalService.create(ownerId, body.name(), body.speciesCode(), body.breedCode(),
                parseBirthDate(body.birthDate()), parseSex(body.sex()), body.weightKg()));
        return Response.status(Response.Status.CREATED).entity(AnimalResponse.from(created)).build();
    }

    @GET
    @Path("/{id}")
    public AnimalResponse findById(@Context HttpServletRequest request, @PathParam("id") long id) {
        long ownerId = requireOwner(request).userId();
        return AnimalResponse.from(call(() -> animalService.findByIdForOwner(id, ownerId)));
    }

    @PUT
    @Path("/{id}")
    public AnimalResponse update(@Context HttpServletRequest request, @PathParam("id") long id,
                                 AnimalRequest body) {
        requireBody(body);
        long ownerId = requireOwner(request).userId();
        return AnimalResponse.from(call(() -> animalService.update(id, ownerId, body.name(), body.speciesCode(),
                body.breedCode(), parseBirthDate(body.birthDate()), parseSex(body.sex()), body.weightKg())));
    }

    private static AuthenticatedUser requireOwner(HttpServletRequest request) {
        AuthenticatedUser identity = AuthFilter.getAuthenticatedUser(request);
        if (identity.role() != UserRole.OWNER) {
            throw ApiException.forbidden("Cette opération est réservée au rôle OWNER.");
        }
        return identity;
    }

    private static void requireBody(AnimalRequest body) {
        if (body == null) throw ApiException.badRequest("Le corps de la requête est obligatoire.");
    }

    private static <T> T call(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (ValidationException ex) {
            throw ApiException.badRequest(ex.getMessage());
        } catch (EntityNotFoundException ex) {
            throw ApiException.notFound(ex.getMessage());
        }
    }

    private static LocalDate parseBirthDate(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException ex) {
            throw ApiException.badRequest("La date de naissance doit respecter le format YYYY-MM-DD.");
        }
    }

    private static com.pawcare.model.Sex parseSex(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return com.pawcare.model.Sex.valueOf(value.strip().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("Le sexe doit être MALE, FEMALE ou UNKNOWN.");
        }
    }

    /** Request deliberately excludes owner ID, database ID, active flag, and timestamps. */
    public record AnimalRequest(String name, String speciesCode, String breedCode, String birthDate,
                                String sex, BigDecimal weightKg) { }

    /** Stable JSON view that does not expose persistence-only ownership data. */
    public record AnimalResponse(Long id, String name, String speciesCode, String breedCode,
                                 String birthDate, String sex, BigDecimal weightKg, boolean active,
                                 String createdAt) {
        private static AnimalResponse from(Animal animal) {
            return new AnimalResponse(animal.id(), animal.name(), animal.speciesCode(), animal.breedCode(),
                    animal.birthDate() == null ? null : animal.birthDate().toString(), animal.sex().name(),
                    animal.weightKg(), animal.active(), animal.createdAt().toString());
        }
    }
}
