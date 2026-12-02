package com.pawcare.api;

import com.pawcare.config.DatabaseConfig;
import com.pawcare.dao.AdoptionListingDao;
import com.pawcare.dao.AdoptionRequestDao;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ApiException;
import com.pawcare.exception.BusinessException;
import com.pawcare.exception.ConflictException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.ValidationException;
import com.pawcare.exception.TransactionException;
import com.pawcare.model.AdoptionListing;
import com.pawcare.model.AdoptionRequest;
import com.pawcare.model.AdoptionStatus;
import com.pawcare.model.Sex;
import com.pawcare.model.ModerationStatus;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.UserRole;
import com.pawcare.service.AdoptionRequestService;
import com.pawcare.service.AdoptionService;
import com.pawcare.service.CatalogXmlService;
import com.pawcare.service.MediaStorageService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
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
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Public approved adoption browsing and authenticated request submission. */
@Path("/adoptions")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public final class AdoptionResource {
    private static final Logger LOGGER = Logger.getLogger(AdoptionResource.class.getName());
    private final AdoptionListingDao listings;
    private final AdoptionRequestDao requests;
    private final AdoptionRequestService requestService;
    private final AdoptionService adoptionService;
    private final MediaStorageService mediaStorage;

    public AdoptionResource() {
        this(new JdbcExecutor(DatabaseConfig::getConnection), CatalogXmlService.getDefaultInstance(), new MediaStorageService());
    }

    public AdoptionResource(JdbcExecutor jdbc) {
        this(jdbc, CatalogXmlService.getDefaultInstance(), new MediaStorageService(
                java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "pawcare-test-media")));
    }

    public AdoptionResource(JdbcExecutor jdbc, CatalogXmlService catalog, MediaStorageService mediaStorage) {
        Objects.requireNonNull(jdbc, "jdbc");
        this.listings = new AdoptionListingDao(jdbc);
        this.requests = new AdoptionRequestDao(jdbc);
        this.requestService = new AdoptionRequestService(jdbc, listings, requests);
        this.adoptionService = new AdoptionService(jdbc, Objects.requireNonNull(catalog, "catalog"));
        this.mediaStorage = Objects.requireNonNull(mediaStorage, "mediaStorage");
    }

    @GET
    public List<ListingResponse> listPublicAvailable() {
        return listings.findPublicAvailable().stream().map(ListingResponse::from).toList();
    }

    @GET
    @Path("/{listingId}")
    public ListingResponse getPublicListing(@PathParam("listingId") long listingId) {
        AdoptionListing listing = call(() -> listings.findById(listingId)
                .orElseThrow(() -> new EntityNotFoundException("Annonce introuvable.")));
        if (listing.moderationStatus() != ModerationStatus.APPROVED
                || listing.adoptionStatus() != AdoptionStatus.AVAILABLE) {
            throw ApiException.notFound("Annonce introuvable.");
        }
        return ListingResponse.from(listing);
    }

    @POST
    @Path("/{listingId}/requests")
    public Response submitRequest(@Context HttpServletRequest request, @PathParam("listingId") long listingId,
                                  AdoptionRequestBody body) {
        if (body == null) throw ApiException.badRequest("Le corps de la demande est obligatoire.");
        AuthenticatedUser requester = requireRole(request, UserRole.OWNER);
        AdoptionListing listing = call(() -> listings.findById(listingId)
                .orElseThrow(() -> new EntityNotFoundException("Annonce d'adoption introuvable.")));
        if (listing.publisherId() == requester.userId()) {
            throw ApiException.badRequest("Le propriétaire ne peut pas demander l'adoption de sa propre annonce.");
        }
        if (body.motivationMessage() == null || body.motivationMessage().isBlank()) {
            throw ApiException.badRequest("Le message de motivation est obligatoire.");
        }
        AdoptionRequest created = call(() -> requestService.createRequest(
                listingId, requester.userId(), body.motivationMessage()));
        return Response.status(Response.Status.CREATED).entity(RequestResponse.from(created)).build();
    }

    @GET
    @Path("/requests/mine")
    public List<RequestResponse> listMyRequests(@Context HttpServletRequest request) {
        AuthenticatedUser requester = requireRole(request, UserRole.OWNER);
        return requests.findByRequesterId(requester.userId()).stream().map(RequestResponse::from).toList();
    }

    @GET
    @Path("/mine")
    public List<OwnerListingResponse> listMyListings(@Context HttpServletRequest request) {
        AuthenticatedUser owner = requireRole(request, UserRole.OWNER);
        return call(() -> adoptionService.findByOwner(owner.userId()).stream().map(OwnerListingResponse::from).toList());
    }

    @POST
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    public Response createListing(@Context HttpServletRequest request,
            @FormDataParam("animalId") String animalId,
            @FormDataParam("title") String title,
            @FormDataParam("animalName") String animalName,
            @FormDataParam("speciesCode") String speciesCode,
            @FormDataParam("breedCode") String breedCode,
            @FormDataParam("ageMonths") String ageMonths,
            @FormDataParam("sex") String sex,
            @FormDataParam("description") String description,
            @FormDataParam("city") String city,
            @FormDataParam("photo") InputStream photo,
            @FormDataParam("photo") FormDataContentDisposition disposition) {
        AuthenticatedUser owner = requireRole(request, UserRole.OWNER);
        if (photo == null || disposition == null || disposition.getFileName() == null)
            throw ApiException.badRequest("Une photo JPEG ou PNG est obligatoire pour l'annonce.");
        Long linkedAnimalId = parseOptionalId(animalId, "animalId");
        Integer parsedAge = parseOptionalAge(ageMonths);
        Sex parsedSex = parseOptionalSex(sex);
        String storedPhoto = mediaStorage.store(photo, disposition.getType(), disposition.getFileName(), disposition.getSize());
        AdoptionListing created;
        try {
            created = call(() -> adoptionService.createListing(owner.userId(), linkedAnimalId,
                    title, animalName, speciesCode, breedCode, parsedAge, parsedSex, description, city, storedPhoto));
        } catch (RuntimeException failure) {
            cleanupNewPhotoAfterFailure(storedPhoto, failure);
            throw failure;
        }
        return Response.status(Response.Status.CREATED).entity(OwnerListingResponse.from(created)).build();
    }

    @PUT
    @Path("/{listingId}")
    public OwnerListingResponse updateListing(@Context HttpServletRequest request, @PathParam("listingId") long listingId,
                                              ListingContentBody body) {
        if (body == null) throw ApiException.badRequest("Le contenu de l'annonce est obligatoire.");
        AuthenticatedUser owner = requireRole(request, UserRole.OWNER);
        return call(() -> OwnerListingResponse.from(adoptionService.updateListing(listingId, owner.userId(),
                body.title(), body.animalName(), body.speciesCode(), body.breedCode(), body.ageMonths(),
                parseOptionalSex(body.sex()), body.description(), body.city())));
    }

    @POST
    @Path("/{listingId}/photo")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    public Response updateListingPhoto(@Context HttpServletRequest request, @PathParam("listingId") long listingId,
            @FormDataParam("photo") InputStream photo,
            @FormDataParam("photo") FormDataContentDisposition disposition) {
        AuthenticatedUser owner = requireRole(request, UserRole.OWNER);
        if (photo == null || disposition == null || disposition.getFileName() == null)
            throw ApiException.badRequest("Une photo JPEG ou PNG est obligatoire.");
        String storedPhoto = mediaStorage.store(photo, disposition.getType(), disposition.getFileName(), disposition.getSize());
        String previousPhoto;
        try {
            previousPhoto = call(() -> adoptionService.updateListingPhoto(listingId, owner.userId(), storedPhoto));
        } catch (RuntimeException failure) {
            cleanupNewPhotoAfterFailure(storedPhoto, failure);
            throw failure;
        }
        cleanupOldPhotoAfterCommit(previousPhoto, storedPhoto);
        return Response.noContent().build();
    }

    void cleanupNewPhotoAfterFailure(String storedPhoto, RuntimeException failure) {
        TransactionException transactionFailure = findTransactionException(failure);
        if (transactionFailure != null && transactionFailure.getOutcome() != TransactionException.Outcome.NOT_COMMITTED) {
            return;
        }
        try {
            Files.deleteIfExists(mediaStorage.resolve(storedPhoto));
        } catch (IOException | RuntimeException cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
        }
    }

    void cleanupOldPhotoAfterCommit(String previousPhoto, String replacementPhoto) {
        if (previousPhoto == null || previousPhoto.isBlank() || previousPhoto.equals(replacementPhoto)) return;
        try {
            if (!adoptionService.isPhotoPathReferenced(previousPhoto)) {
                Files.deleteIfExists(mediaStorage.resolve(previousPhoto));
            }
        } catch (IOException | RuntimeException cleanupFailure) {
            LOGGER.log(Level.WARNING, "Could not clean up a replaced adoption photo after commit.");
        }
    }

    private static TransactionException findTransactionException(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof TransactionException transactionFailure) return transactionFailure;
        }
        return null;
    }

    @PATCH
    @Path("/{listingId}/status")
    public Response closeListing(@Context HttpServletRequest request, @PathParam("listingId") long listingId,
                                 ListingStatusBody body) {
        if (body == null || !"CANCELLED".equalsIgnoreCase(body.status() == null ? "" : body.status().strip()))
            throw ApiException.badRequest("Le seul statut autorisé par cette opération est CANCELLED.");
        AuthenticatedUser owner = requireRole(request, UserRole.OWNER);
        call(() -> { adoptionService.closeListing(listingId, owner.userId()); return Boolean.TRUE; });
        return Response.noContent().build();
    }

    @GET
    @Path("/{listingId}/requests")
    public List<RequestResponse> listReceivedRequests(@Context HttpServletRequest request,
                                                       @PathParam("listingId") long listingId) {
        AuthenticatedUser owner = requireRole(request, UserRole.OWNER);
        return call(() -> adoptionService.findRequestsForOwnerListing(listingId, owner.userId())
                .stream().map(RequestResponse::from).toList());
    }

    @GET
    @Path("/{listingId}/photo")
    @Produces({"image/jpeg", "image/png"})
    public Response getPhoto(@Context HttpServletRequest request, @PathParam("listingId") long listingId) {
        AdoptionListing listing = call(() -> listings.findById(listingId)
                .orElseThrow(() -> new EntityNotFoundException("Annonce introuvable.")));
        boolean visible = listing.moderationStatus() == ModerationStatus.APPROVED
                && listing.adoptionStatus() == AdoptionStatus.AVAILABLE;
        Object identity = request == null ? null : request.getAttribute(AuthFilter.AUTHENTICATED_USER_ATTR);
        if (!visible && (!(identity instanceof AuthenticatedUser user)
                || (user.role() != UserRole.ADMIN && user.userId() != listing.publisherId())))
            throw ApiException.notFound("Annonce introuvable.");
        if (listing.photoPath() == null || listing.photoPath().isBlank()) throw ApiException.notFound("Photo introuvable.");
        java.nio.file.Path file = mediaStorage.resolve(listing.photoPath());
        if (!Files.isRegularFile(file)) throw ApiException.notFound("Photo introuvable.");
        String contentType = listing.photoPath().toLowerCase().endsWith(".png") ? "image/png" : "image/jpeg";
        StreamingOutput output = stream -> Files.copy(file, stream);
        return Response.ok(output, contentType).build();
    }


    private static AuthenticatedUser requireRole(HttpServletRequest request, UserRole role) {
        AuthenticatedUser user = AuthFilter.getAuthenticatedUser(request);
        if (user.role() != role) throw ApiException.forbidden("Cette opération est réservée au rôle " + role + ".");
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

    public record AdoptionRequestBody(String motivationMessage) { }
    public record ListingContentBody(String title, String animalName, String speciesCode, String breedCode,
                                     Integer ageMonths, String sex, String description, String city) { }
    public record ListingStatusBody(String status) { }

    /** Omits publisher identity and moderation internals. */
    public record ListingResponse(Long id, String title, String animalName, String speciesCode,
                                  String breedCode, Integer ageMonths, String sex, String description,
                                  String city, String photoPath, String status) {
        private static ListingResponse from(AdoptionListing listing) {
            return new ListingResponse(listing.id(), listing.title(), listing.animalName(), listing.speciesCode(),
                    listing.breedCode(), listing.ageMonths(), listing.sex().name(), listing.description(),
                    listing.city(), listing.photoPath(), listing.adoptionStatus().name());
        }
    }

    /** Does not expose requester account IDs or private account information. */
    public record RequestResponse(Long id, Long listingId, String motivationMessage, String status,
                                  String responseNote, String createdAt, String updatedAt) {
        public static RequestResponse from(AdoptionRequest request) {
            return new RequestResponse(request.id(), request.listingId(), request.motivationMessage(),
                    request.status().name(), request.responseNote(), request.createdAt().toString(),
                    request.updatedAt().toString());
        }
    }

    public record OwnerListingResponse(Long id, Long animalId, String title, String animalName, String speciesCode,
            String breedCode, Integer ageMonths, String sex, String description, String city, String photoPath,
            String adoptionStatus, String moderationStatus, String moderationReason, String createdAt, String updatedAt) {
        private static OwnerListingResponse from(AdoptionListing listing) {
            return new OwnerListingResponse(listing.id(), listing.animalId(), listing.title(), listing.animalName(),
                    listing.speciesCode(), listing.breedCode(), listing.ageMonths(), listing.sex().name(),
                    listing.description(), listing.city(), listing.photoPath(), listing.adoptionStatus().name(),
                    listing.moderationStatus().name(), listing.moderationReason(), listing.createdAt().toString(),
                    listing.updatedAt().toString());
        }
    }

    private static Long parseOptionalId(String value, String field) {
        if (value == null || value.isBlank()) return null;
        try { long id = Long.parseLong(value); if (id <= 0) throw new NumberFormatException(); return id; }
        catch (NumberFormatException ex) { throw ApiException.badRequest(field + " doit être un identifiant positif."); }
    }

    private static Integer parseOptionalAge(String value) {
        if (value == null || value.isBlank()) return null;
        try { int age = Integer.parseInt(value); if (age < 0) throw new NumberFormatException(); return age; }
        catch (NumberFormatException ex) { throw ApiException.badRequest("ageMonths doit être un entier positif ou nul."); }
    }

    private static Sex parseSex(String value) {
        try { return Sex.valueOf(value == null ? "" : value.strip().toUpperCase()); }
        catch (IllegalArgumentException ex) { throw ApiException.badRequest("Le sexe doit être MALE, FEMALE ou UNKNOWN."); }
    }

    private static Sex parseOptionalSex(String value) {
        if (value == null || value.isBlank()) return null;
        return parseSex(value);
    }
}
