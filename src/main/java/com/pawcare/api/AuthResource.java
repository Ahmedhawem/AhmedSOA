package com.pawcare.api;

import com.pawcare.model.User;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.service.AuthService;
import com.pawcare.exception.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.time.LocalDateTime;
import java.util.Objects;

/** REST endpoints for login, public owner registration, and the authenticated user's profile. */
@Path("/auth")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class AuthResource {
    private final AuthService authService;

    public AuthResource() {
        this(new AuthService());
    }

    public AuthResource(AuthService authService) {
        this.authService = Objects.requireNonNull(authService, "authService ne doit pas être null");
    }

    @POST
    @Path("/login")
    public Response login(LoginRequest request) {
        if (request == null) {
            throw ApiException.badRequest("Le corps de la requête est obligatoire.");
        }
        AuthService.AuthResult result = authService.login(request.email(), request.password());
        return Response.ok(new AuthResponse(result.token(), UserResponse.from(result.user()))).build();
    }

    @POST
    @Path("/register")
    public Response registerOwner(OwnerRegistrationRequest request) {
        if (request == null) {
            throw ApiException.badRequest("Le corps de la requête est obligatoire.");
        }
        User created = authService.registerOwner(request.firstName(), request.lastName(), request.email(),
                request.password(), request.phone());
        return Response.status(Response.Status.CREATED).entity(UserResponse.from(created)).build();
    }

    @GET
    @Path("/me")
    public UserResponse me(@Context HttpServletRequest request) {
        AuthenticatedUser identity = AuthFilter.getAuthenticatedUser(request);
        return UserResponse.from(authService.getActiveUser(identity.userId()));
    }

    public record LoginRequest(String email, String password) {
    }

    /** Deliberately has no role property; public registrations always create OWNER accounts. */
    public record OwnerRegistrationRequest(
            String firstName,
            String lastName,
            String email,
            String password,
            String phone) {
    }

    public record AuthResponse(String token, UserResponse user) {
    }

    /** Safe API view that intentionally excludes the password hash. */
    public record UserResponse(
            Long id,
            String firstName,
            String lastName,
            String email,
            String phone,
            String role,
            boolean active) {
        private static UserResponse from(User user) {
            return new UserResponse(user.id(), user.firstName(), user.lastName(), user.email(), user.phone(),
                    user.role().name(), user.active());
        }
    }
}
