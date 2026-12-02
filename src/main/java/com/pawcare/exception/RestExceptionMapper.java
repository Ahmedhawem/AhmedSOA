package com.pawcare.exception;

import com.pawcare.model.ErrorResponse;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Convertisseur centralisé d'exceptions REST vers des réponses JSON homogènes,
 * sans exposer de traces internes ni de secrets.
 */
@Provider
public class RestExceptionMapper implements ExceptionMapper<Throwable> {

    private static final Logger LOGGER = Logger.getLogger(RestExceptionMapper.class.getName());

    @Override
    public Response toResponse(Throwable exception) {
        if (exception instanceof ApiException apiEx) {
            return jsonError(apiEx.getStatus(), apiEx.getError(), apiEx.getMessage());
        }
        if (exception instanceof SpeciesNotFoundException) {
            return jsonError(404, "Not Found", "Espèce inconnue dans le catalogue.");
        }
        if (exception instanceof CatalogException) {
            LOGGER.log(Level.SEVERE, "Erreur catalogue XML non interceptée", exception);
            return jsonError(500, "Internal Server Error", "Le référentiel XML est indisponible ou invalide.");
        }
        if (hasDatabaseFailure(exception)) {
            // JDBC driver messages can contain connection details; keep the server log generic.
            LOGGER.log(Level.SEVERE, "Échec d'une opération de base de données.");
            return jsonError(500, "Internal Server Error", "Une erreur interne est survenue.");
        }
        if (exception instanceof WebApplicationException webEx) {
            Response raw = webEx.getResponse();
            int status = raw != null ? raw.getStatus() : 500;
            String reason = raw != null && raw.getStatusInfo() != null
                    ? raw.getStatusInfo().getReasonPhrase()
                    : "HTTP Error";
            String safeMessage = status >= 500
                    ? "Une erreur interne est survenue."
                    : "Requête invalide ou ressource introuvable.";
            if (status >= 500) {
                LOGGER.log(Level.SEVERE, "Erreur HTTP serveur", exception);
            }
            return jsonError(status, reason, safeMessage);
        }

        LOGGER.log(Level.SEVERE, "Exception serveur inattendue", exception);
        return jsonError(500, "Internal Server Error", "Une erreur interne est survenue.");
    }

    private static Response jsonError(int status, String error, String message) {
        return Response.status(status)
                .type(MediaType.APPLICATION_JSON_TYPE)
                .entity(ErrorResponse.of(status, error, message))
                .build();
    }

    private static boolean hasDatabaseFailure(Throwable exception) {
        for (Throwable current = exception; current != null; current = current.getCause()) {
            if (current instanceof DataAccessException || current instanceof TransactionException) return true;
        }
        return false;
    }
}
