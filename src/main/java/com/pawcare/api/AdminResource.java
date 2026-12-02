package com.pawcare.api;

import com.pawcare.config.DatabaseConfig;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ApiException;
import com.pawcare.exception.BusinessException;
import com.pawcare.exception.ConflictException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.ValidationException;
import com.pawcare.model.LostFoundReport;
import com.pawcare.model.AdoptionListing;
import com.pawcare.model.User;
import com.pawcare.model.VeterinarianProfile;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.UserRole;
import com.pawcare.service.AdminService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Admin-only endpoints for account status and supported moderation work. */
@Path("/admin")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public final class AdminResource {
    private final AdminService adminService;

    public AdminResource() {
        this(new AdminService(new JdbcExecutor(DatabaseConfig::getConnection)));
    }

    public AdminResource(AdminService adminService) {
        this.adminService = Objects.requireNonNull(adminService, "adminService");
    }

    @GET
    @Path("/users")
    public List<UserResponse> listUsers(@Context HttpServletRequest request) {
        requireAdmin(request);
        return adminService.findUsers().stream().map(UserResponse::from).toList();
    }

    @GET
    @Path("/users/{userId}")
    public UserResponse getUser(@Context HttpServletRequest request, @PathParam("userId") long userId) {
        requireAdmin(request);
        return call(() -> UserResponse.from(adminService.findUser(userId)));
    }

    @GET
    @Path("/users/{userId}/status")
    public UserStatusResponse getUserStatus(@Context HttpServletRequest request,
                                            @PathParam("userId") long userId) {
        requireAdmin(request);
        return call(() -> {
            User user = adminService.findUser(userId);
            return new UserStatusResponse(user.id(), user.active());
        });
    }

    @PATCH
    @Path("/users/{userId}/status")
    public UserResponse setUserStatus(@Context HttpServletRequest request, @PathParam("userId") long userId,
                                      UserStatusRequest body) {
        if (body == null || body.active() == null) {
            throw ApiException.badRequest("Le champ active est obligatoire.");
        }
        AuthenticatedUser administrator = requireAdmin(request);
        return call(() -> UserResponse.from(adminService.setUserActive(
                administrator.userId(), userId, body.active())));
    }

    @GET
    @Path("/veterinarians")
    public List<VeterinarianResponse> listVeterinarianProfiles(@Context HttpServletRequest request) {
        requireAdmin(request);
        return adminService.findVeterinarianProfiles().stream().map(VeterinarianResponse::from).toList();
    }

    /** Creates only an inactive VETERINARIAN account; no client-supplied role is accepted. */
    @POST
    @Path("/veterinarians")
    public Response createVeterinarian(@Context HttpServletRequest request, CreateVeterinarianRequest body) {
        if (body == null) throw ApiException.badRequest("Les informations du vétérinaire sont obligatoires.");
        requireAdmin(request);
        User created = call(() -> adminService.createVeterinarian(body.firstName(), body.lastName(), body.email(),
                body.password(), body.phone(), body.licenseNumber(), body.specialty(), body.clinicAddress()));
        return Response.status(Response.Status.CREATED).entity(UserResponse.from(created)).build();
    }

    @PUT
    @Path("/veterinarians/{userId}")
    public VeterinarianResponse updateVeterinarian(@Context HttpServletRequest request,
            @PathParam("userId") long userId, VeterinarianProfileRequest body) {
        if (body == null || body.available() == null) throw ApiException.badRequest("Le champ available est obligatoire.");
        requireAdmin(request);
        return call(() -> VeterinarianResponse.from(adminService.updateVeterinarianProfile(userId,
                body.licenseNumber(), body.specialty(), body.clinicAddress(), body.available())));
    }

    @GET
    @Path("/moderation/pending/lost-found")
    public List<PendingReportResponse> listPendingLostFound(@Context HttpServletRequest request) {
        requireAdmin(request);
        return adminService.findPendingLostFoundReports().stream().map(PendingReportResponse::from).toList();
    }

    @GET
    @Path("/moderation/pending/adoptions")
    public List<PendingAdoptionResponse> listPendingAdoptions(@Context HttpServletRequest request) {
        requireAdmin(request);
        return adminService.findPendingAdoptionListings().stream().map(PendingAdoptionResponse::from).toList();
    }

    @PATCH
    @Path("/adoptions/{listingId}/moderation")
    public Response moderateAdoption(@Context HttpServletRequest request,
            @PathParam("listingId") long listingId, ModerationRequest body) {
        if (body == null) throw ApiException.badRequest("La décision de modération est obligatoire.");
        AuthenticatedUser administrator = requireAdmin(request);
        boolean updated = call(() -> adminService.moderateAdoptionListing(
                listingId, body.decision(), body.reason(), administrator.userId()));
        if (!updated) throw ApiException.conflict("L'annonce n'est plus en attente de modération.");
        return Response.noContent().build();
    }

    @PATCH
    @Path("/lost-found/{reportId}/moderation")
    public Response moderateLostFound(@Context HttpServletRequest request,
                                      @PathParam("reportId") long reportId, ModerationRequest body) {
        if (body == null) throw ApiException.badRequest("La décision de modération est obligatoire.");
        AuthenticatedUser administrator = requireAdmin(request);
        boolean updated = call(() -> adminService.moderateLostFoundReport(
                reportId, body.decision(), body.reason(), administrator.userId()));
        if (!updated) throw ApiException.conflict("Le signalement n'est plus en attente de modération.");
        return Response.noContent().build();
    }

    private static AuthenticatedUser requireAdmin(HttpServletRequest request) {
        AuthenticatedUser identity = AuthFilter.getAuthenticatedUser(request);
        if (identity.role() != UserRole.ADMIN) {
            throw ApiException.forbidden("Cette opération est réservée au rôle ADMIN.");
        }
        return identity;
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

    public record UserStatusRequest(Boolean active) { }
    public record CreateVeterinarianRequest(String firstName, String lastName, String email, String password,
                                            String phone, String licenseNumber, String specialty, String clinicAddress) { }
    public record VeterinarianProfileRequest(String licenseNumber, String specialty, String clinicAddress,
                                             Boolean available) { }
    public record ModerationRequest(String decision, String reason) { }
    public record UserStatusResponse(Long id, boolean active) { }

    /** Safe account view: password hashes and phone numbers are not exposed. */
    public record UserResponse(Long id, String firstName, String lastName, String email,
                               String role, boolean active, String createdAt) {
        private static UserResponse from(User user) {
            return new UserResponse(user.id(), user.firstName(), user.lastName(), user.email(),
                    user.role().name(), user.active(), user.createdAt().toString());
        }
    }

    public record VeterinarianResponse(Long userId, String licenseNumber, String specialty,
                                       String clinicAddress, boolean available) {
        private static VeterinarianResponse from(VeterinarianProfile profile) {
            return new VeterinarianResponse(profile.userId(), profile.licenseNumber(), profile.specialty(),
                    profile.clinicAddress(), profile.available());
        }
    }

    /** Admin queue item omits reporter account identity and moderation internals. */
    public record PendingReportResponse(Long id, String reportType, String animalName, String speciesCode,
                                        String breedCode, String description, String photoPath, String eventDate,
                                        String location, String contactPhone, String status, String createdAt) {
        private static PendingReportResponse from(LostFoundReport report) {
            return new PendingReportResponse(report.id(), report.reportType().name(), report.animalName(),
                    report.speciesCode(), report.breedCode(), report.description(), report.photoPath(),
                    report.eventDate().toString(), report.location(), report.contactPhone(), report.status().name(),
                    report.createdAt().toString());
        }
    }

    public record PendingAdoptionResponse(Long id, Long animalId, String title, String animalName,
            String speciesCode, String breedCode, Integer ageMonths, String sex, String description,
            String city, String photoPath, String moderationStatus, String createdAt) {
        private static PendingAdoptionResponse from(AdoptionListing listing) {
            return new PendingAdoptionResponse(listing.id(), listing.animalId(), listing.title(), listing.animalName(),
                    listing.speciesCode(), listing.breedCode(), listing.ageMonths(), listing.sex().name(),
                    listing.description(), listing.city(), listing.photoPath(), listing.moderationStatus().name(),
                    listing.createdAt().toString());
        }
    }
}
