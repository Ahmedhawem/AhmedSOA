package com.pawcare.api;

import com.pawcare.config.DatabaseConfig;
import com.pawcare.dao.AnimalDao;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.dao.VeterinarianProfileDao;
import com.pawcare.exception.ApiException;
import com.pawcare.model.Animal;
import com.pawcare.model.VeterinarianProfile;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.UserRole;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;

import java.util.List;
import java.util.Objects;

/** Public veterinarian directory and care-scoped veterinarian patient list. */
@Path("/veterinarians")
@Produces(MediaType.APPLICATION_JSON)
public final class VeterinarianResource {
    private final VeterinarianProfileDao profiles;
    private final AnimalDao animals;

    public VeterinarianResource() {
        this(new JdbcExecutor(DatabaseConfig::getConnection));
    }

    public VeterinarianResource(JdbcExecutor jdbc) {
        Objects.requireNonNull(jdbc, "jdbc");
        this.profiles = new VeterinarianProfileDao(jdbc);
        this.animals = new AnimalDao(jdbc);
    }

    /** No license number, email, phone, or inactive/unavailable profile is exposed. */
    @GET
    @Path("/available")
    public List<AvailableVeterinarianResponse> listAvailable() {
        return profiles.findAvailableActive().stream().map(AvailableVeterinarianResponse::from).toList();
    }

    /** Returns only animals with an accepted/completed appointment or recorded care by this vet. */
    @GET
    @Path("/me/patients")
    public List<PatientResponse> listMyPatients(@Context HttpServletRequest request) {
        AuthenticatedUser veterinarian = AuthFilter.getAuthenticatedUser(request);
        if (veterinarian.role() != UserRole.VETERINARIAN) {
            throw ApiException.forbidden("Cette opération est réservée au rôle VETERINARIAN.");
        }
        return animals.findByVeterinarianId(veterinarian.userId()).stream().map(PatientResponse::from).toList();
    }

    public record AvailableVeterinarianResponse(long id, String specialty, String clinicAddress) {
        private static AvailableVeterinarianResponse from(VeterinarianProfile profile) {
            return new AvailableVeterinarianResponse(profile.userId(), profile.specialty(), profile.clinicAddress());
        }
    }

    /** Omits owner identity and account information. */
    public record PatientResponse(long id, String name, String speciesCode, String breedCode,
                                  String birthDate, String sex, java.math.BigDecimal weightKg) {
        private static PatientResponse from(Animal animal) {
            return new PatientResponse(animal.id(), animal.name(), animal.speciesCode(), animal.breedCode(),
                    animal.birthDate() == null ? null : animal.birthDate().toString(), animal.sex().name(),
                    animal.weightKg());
        }
    }
}
