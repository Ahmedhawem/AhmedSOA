package com.pawcare.api;

import com.pawcare.config.DatabaseConfig;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ApiException;
import com.pawcare.exception.BusinessException;
import com.pawcare.exception.ConflictException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.ValidationException;
import com.pawcare.model.AdoptionRequest;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.UserRole;
import com.pawcare.service.AdoptionService;
import com.pawcare.service.CatalogXmlService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;

import java.util.Objects;
import java.util.function.Supplier;

/** Applicant and listing-owner operations on individual adoption requests. */
@Path("/adoption-requests")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public final class AdoptionRequestResource {
    private final AdoptionService adoptions;

    public AdoptionRequestResource() {
        this(new JdbcExecutor(DatabaseConfig::getConnection));
    }

    public AdoptionRequestResource(JdbcExecutor jdbc) {
        this.adoptions = new AdoptionService(Objects.requireNonNull(jdbc, "jdbc"), CatalogXmlService.getDefaultInstance());
    }

    @PATCH
    @Path("/{requestId}/decision")
    public AdoptionResource.RequestResponse decide(@Context HttpServletRequest request,
            @PathParam("requestId") long requestId, DecisionBody body) {
        if (body == null) throw ApiException.badRequest("La décision est obligatoire.");
        AuthenticatedUser owner = requireOwner(request);
        AdoptionRequest result = call(() -> adoptions.decideRequest(
                requestId, owner.userId(), body.decision(), body.responseNote()));
        return AdoptionResource.RequestResponse.from(result);
    }

    @PATCH
    @Path("/{requestId}/cancel")
    public AdoptionResource.RequestResponse cancel(@Context HttpServletRequest request,
            @PathParam("requestId") long requestId) {
        AuthenticatedUser applicant = requireOwner(request);
        return AdoptionResource.RequestResponse.from(call(() -> adoptions.cancelRequest(requestId, applicant.userId())));
    }

    private static AuthenticatedUser requireOwner(HttpServletRequest request) {
        AuthenticatedUser user = AuthFilter.getAuthenticatedUser(request);
        if (user.role() != UserRole.OWNER) throw ApiException.forbidden("Cette opération est réservée au rôle OWNER.");
        return user;
    }

    private static <T> T call(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (ConflictException ex) {
            throw ApiException.conflict(ex.getMessage());
        } catch (ValidationException ex) {
            throw ApiException.badRequest(ex.getMessage());
        } catch (EntityNotFoundException ex) {
            throw ApiException.notFound(ex.getMessage());
        } catch (BusinessException ex) {
            throw ApiException.badRequest(ex.getMessage());
        }
    }

    public record DecisionBody(String decision, String responseNote) { }
}
