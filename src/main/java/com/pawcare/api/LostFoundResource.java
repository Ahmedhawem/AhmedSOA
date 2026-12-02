package com.pawcare.api;

import com.pawcare.config.DatabaseConfig;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.dao.LostFoundReportDao;
import com.pawcare.exception.ApiException;
import com.pawcare.exception.BusinessException;
import com.pawcare.exception.ConflictException;
import com.pawcare.exception.DataAccessException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.TransactionException;
import com.pawcare.exception.ValidationException;
import com.pawcare.model.LostFoundReport;
import com.pawcare.model.ModerationStatus;
import com.pawcare.model.ReportStatus;
import com.pawcare.model.ReportType;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.UserRole;
import com.pawcare.service.CatalogXmlService;
import com.pawcare.service.LostFoundReportService;
import com.pawcare.service.MediaStorageService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import org.glassfish.jersey.media.multipart.FormDataContentDisposition;
import org.glassfish.jersey.media.multipart.FormDataParam;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Lost-and-found reports with public approved visibility and reporter/admin access to private states. */
@Path("/lost-found")
@Produces(MediaType.APPLICATION_JSON)
public final class LostFoundResource {
    private final LostFoundReportService reportService;
    private final CatalogXmlService catalog;
    private final MediaStorageService mediaStorage;

    public LostFoundResource() {
        this(new JdbcExecutor(DatabaseConfig::getConnection), CatalogXmlService.getDefaultInstance(),
                new MediaStorageService());
    }

    public LostFoundResource(JdbcExecutor jdbc, CatalogXmlService catalog, MediaStorageService mediaStorage) {
        this.reportService = new LostFoundReportService(new LostFoundReportDao(Objects.requireNonNull(jdbc, "jdbc")));
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.mediaStorage = Objects.requireNonNull(mediaStorage, "mediaStorage");
    }

    @GET
    public List<ReportResponse> listApproved() {
        return reportService.findApproved().stream().map(ReportResponse::from).toList();
    }

    @GET
    @Path("/mine")
    public List<ReportResponse> listMine(@Context HttpServletRequest request) {
        AuthenticatedUser reporter = AuthFilter.getAuthenticatedUser(request);
        return reportService.findByReporterId(reporter.userId()).stream().map(ReportResponse::from).toList();
    }

    @GET
    @Path("/{reportId}")
    public ReportResponse getReport(@Context HttpServletRequest request, @PathParam("reportId") long reportId) {
        return ReportResponse.from(visibleReport(request, reportId));
    }

    @GET
    @Path("/{reportId}/photo")
    @Produces({"image/jpeg", "image/png"})
    public Response getPhoto(@Context HttpServletRequest request, @PathParam("reportId") long reportId) {
        LostFoundReport report = visibleReport(request, reportId);
        if (report.photoPath() == null || report.photoPath().isBlank()) {
            throw ApiException.notFound("Photo introuvable.");
        }
        java.nio.file.Path file = mediaStorage.resolve(report.photoPath());
        if (!Files.isRegularFile(file)) throw ApiException.notFound("Photo introuvable.");
        String contentType = report.photoPath().toLowerCase().endsWith(".png") ? "image/png" : "image/jpeg";
        StreamingOutput output = stream -> Files.copy(file, stream);
        return Response.ok(output, contentType).build();
    }

    @POST
    @Path("")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    public Response create(@Context HttpServletRequest request,
            @FormDataParam("reportType") String reportType,
            @FormDataParam("animalName") String animalName,
            @FormDataParam("speciesCode") String speciesCode,
            @FormDataParam("breedCode") String breedCode,
            @FormDataParam("description") String description,
            @FormDataParam("eventDate") String eventDate,
            @FormDataParam("location") String location,
            @FormDataParam("contactPhone") String contactPhone,
            @FormDataParam("photo") InputStream photo,
            @FormDataParam("photo") FormDataContentDisposition photoDisposition) {
        AuthenticatedUser reporter = AuthFilter.getAuthenticatedUser(request);
        ReportType type = parseType(reportType);
        LocalDate date = parseDate(eventDate);
        validateText(animalName, 80, "Le nom de l'animal est trop long.", true);
        validateText(description, Integer.MAX_VALUE, "La description est obligatoire.", false);
        validateText(location, 180, "La localisation est obligatoire ou trop longue.", false);
        validateText(contactPhone, 30, "Le contact est obligatoire ou trop long.", false);
        if (!catalog.isValidSpeciesAndBreed(speciesCode, breedCode)) {
            throw ApiException.badRequest("Le couple espèce/race est invalide dans le catalogue.");
        }
        if (photo == null || photoDisposition == null || photoDisposition.getFileName() == null) {
            throw ApiException.badRequest("Une photo JPEG ou PNG est obligatoire pour le signalement.");
        }
        if (date.isAfter(LocalDate.now())) throw ApiException.badRequest("La date de l'événement ne peut pas être dans le futur.");

        String storedPhoto = mediaStorage.store(photo, photoDisposition.getType(),
                photoDisposition.getFileName(), photoDisposition.getSize());
        try {
            LostFoundReport pending = new LostFoundReport(null, reporter.userId(), type, blankToNull(animalName),
                    speciesCode.strip(), breedCode.strip(), description, storedPhoto, date, location, contactPhone,
                    type == ReportType.LOST ? ReportStatus.LOST : ReportStatus.FOUND,
                    ModerationStatus.PENDING_REVIEW, null, null, null, null, null);
            LostFoundReport created = call(() -> reportService.create(pending));
            return Response.status(Response.Status.CREATED).entity(ReportResponse.from(created)).build();
        } catch (RuntimeException failure) {
            cleanupPhotoAfterFailure(storedPhoto, failure);
            throw failure;
        }
    }

    /** Deletes an uploaded image only when the database confirms that the report was not committed. */
    void cleanupPhotoAfterFailure(String storedPhoto, RuntimeException failure) {
        TransactionException transactionFailure = findTransactionException(failure);
        boolean confirmedNotCommitted = transactionFailure != null
                ? transactionFailure.getOutcome() == TransactionException.Outcome.NOT_COMMITTED
                : failure instanceof ApiException || failure instanceof BusinessException
                || failure instanceof DataAccessException;
        if (!confirmedNotCommitted) {
            return;
        }
        try {
            Files.deleteIfExists(mediaStorage.resolve(storedPhoto));
        } catch (IOException | RuntimeException cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
        }
    }

    private static TransactionException findTransactionException(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof TransactionException transactionFailure) return transactionFailure;
        }
        return null;
    }

    @PATCH
    @Path("/{reportId}/status")
    @Consumes(MediaType.APPLICATION_JSON)
    public ReportResponse updateStatus(@Context HttpServletRequest request, @PathParam("reportId") long reportId,
                                       StatusRequest body) {
        if (body == null) throw ApiException.badRequest("Le statut cible est obligatoire.");
        AuthenticatedUser reporter = AuthFilter.getAuthenticatedUser(request);
        LostFoundReport current = call(() -> reportService.getById(reportId));
        if (current.reporterId() != reporter.userId()) {
            throw ApiException.forbidden("Seul l'auteur du signalement peut modifier son statut.");
        }
        ReportStatus target = parseStatus(body.status());
        if (!call(() -> reportService.updateStatus(reportId, current.status(), target))) {
            throw ApiException.conflict("Le statut du signalement a changé; rechargez-le puis réessayez.");
        }
        return ReportResponse.from(call(() -> reportService.getById(reportId)));
    }

    @PATCH
    @Path("/{reportId}/moderation")
    @Consumes(MediaType.APPLICATION_JSON)
    public ReportResponse moderate(@Context HttpServletRequest request, @PathParam("reportId") long reportId,
                                   ModerationRequest body) {
        if (body == null) throw ApiException.badRequest("La décision de modération est obligatoire.");
        AuthenticatedUser moderator = requireAdmin(request);
        ModerationStatus decision = parseModeration(body.decision());
        if (!call(() -> reportService.moderate(reportId, decision, body.reason(), moderator.userId()))) {
            throw ApiException.conflict("Le signalement n'est plus en attente de modération.");
        }
        return ReportResponse.from(call(() -> reportService.getById(reportId)));
    }

    private LostFoundReport visibleReport(HttpServletRequest request, long id) {
        LostFoundReport report = call(() -> reportService.getById(id));
        if (report.moderationStatus() == ModerationStatus.APPROVED) return report;
        Object identity = request == null ? null : request.getAttribute(AuthFilter.AUTHENTICATED_USER_ATTR);
        if (!(identity instanceof AuthenticatedUser viewer)) {
            throw ApiException.notFound("Signalement introuvable.");
        }
        if (viewer.role() == UserRole.ADMIN || viewer.userId() == report.reporterId()) return report;
        throw ApiException.notFound("Signalement introuvable.");
    }

    private static AuthenticatedUser requireAdmin(HttpServletRequest request) {
        AuthenticatedUser user = AuthFilter.getAuthenticatedUser(request);
        if (user.role() != UserRole.ADMIN) throw ApiException.forbidden("Cette opération est réservée au rôle ADMIN.");
        return user;
    }

    private static ReportType parseType(String value) {
        try { return ReportType.valueOf(value == null ? "" : value.strip().toUpperCase()); }
        catch (IllegalArgumentException ex) { throw ApiException.badRequest("Le type doit être LOST ou FOUND."); }
    }

    private static ReportStatus parseStatus(String value) {
        try { return ReportStatus.valueOf(value == null ? "" : value.strip().toUpperCase()); }
        catch (IllegalArgumentException ex) { throw ApiException.badRequest("Le statut demandé est invalide."); }
    }

    private static ModerationStatus parseModeration(String value) {
        try { return ModerationStatus.valueOf(value == null ? "" : value.strip().toUpperCase()); }
        catch (IllegalArgumentException ex) { throw ApiException.badRequest("La décision doit être APPROVED ou REJECTED."); }
    }

    private static LocalDate parseDate(String value) {
        try { return LocalDate.parse(value); }
        catch (DateTimeParseException | NullPointerException ex) {
            throw ApiException.badRequest("La date de l'événement doit respecter le format YYYY-MM-DD.");
        }
    }

    private static void validateText(String value, int maxLength, String message, boolean optional) {
        if ((value == null || value.isBlank()) && !optional) throw ApiException.badRequest(message);
        if (value != null && value.strip().length() > maxLength) throw ApiException.badRequest(message);
    }

    private static String blankToNull(String value) { return value == null || value.isBlank() ? null : value.strip(); }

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

    public record StatusRequest(String status) { }
    public record ModerationRequest(String decision, String reason) { }

    /** Omits reporter ID and moderation details; contact phone is intentionally public only after approval. */
    public record ReportResponse(Long id, String reportType, String animalName, String speciesCode,
                                 String breedCode, String description, String photoPath, String eventDate,
                                 String location, String contactPhone, String status, String moderationStatus,
                                 String createdAt, String updatedAt) {
        private static ReportResponse from(LostFoundReport report) {
            return new ReportResponse(report.id(), report.reportType().name(), report.animalName(),
                    report.speciesCode(), report.breedCode(), report.description(), report.photoPath(),
                    report.eventDate().toString(), report.location(), report.contactPhone(), report.status().name(),
                    report.moderationStatus().name(), report.createdAt().toString(), report.updatedAt().toString());
        }
    }
}
