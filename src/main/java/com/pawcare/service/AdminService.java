package com.pawcare.service;

import com.pawcare.dao.JdbcExecutor;
import com.pawcare.dao.LostFoundReportDao;
import com.pawcare.dao.UserDao;
import com.pawcare.dao.VeterinarianProfileDao;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ConflictException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.ValidationException;
import com.pawcare.model.LostFoundReport;
import com.pawcare.model.AdoptionListing;
import com.pawcare.model.ModerationStatus;
import com.pawcare.model.User;
import com.pawcare.model.VeterinarianProfile;
import com.pawcare.security.PasswordHasher;
import com.pawcare.security.UserRole;

import java.util.List;
import java.util.Objects;
import java.sql.SQLException;

/** Small service for Admin operations explicitly defined by Phase 1. */
public final class AdminService {
    private final JdbcExecutor jdbc;
    private final UserDao users;
    private final VeterinarianProfileDao veterinarians;
    private final LostFoundReportService lostFoundReports;
    private final AdoptionService adoptions;

    public AdminService(JdbcExecutor jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.users = new UserDao(jdbc);
        this.veterinarians = new VeterinarianProfileDao(jdbc);
        this.lostFoundReports = new LostFoundReportService(new LostFoundReportDao(jdbc));
        this.adoptions = new AdoptionService(jdbc, CatalogXmlService.getDefaultInstance());
    }

    public List<User> findUsers() {
        return users.findAll();
    }

    public User findUser(long userId) {
        requirePositiveId(userId);
        return users.findById(userId).orElseThrow(() -> new EntityNotFoundException("Utilisateur introuvable."));
    }

    /** Changes only users.active; role, password hash, profile fields and creation time are retained. */
    public User setUserActive(long administratorId, long userId, boolean active) {
        requirePositiveId(administratorId);
        requirePositiveId(userId);
        if (administratorId == userId && !active) {
            throw new ConflictException("L'administrateur connecté ne peut pas désactiver son propre compte.");
        }
        User current = findUser(userId);
        User updated = new User(current.id(), current.firstName(), current.lastName(), current.email(),
                current.passwordHash(), current.phone(), current.role(), active, current.createdAt());
        return users.update(updated).orElseThrow(() -> new EntityNotFoundException("Utilisateur introuvable."));
    }

    public List<VeterinarianProfile> findVeterinarianProfiles() {
        return veterinarians.findAll();
    }

    /** Creates an Admin-managed veterinarian account as inactive and unavailable until reviewed. */
    public User createVeterinarian(String firstName, String lastName, String email, String password, String phone,
                                   String licenseNumber, String specialty, String clinicAddress) {
        String first = required(firstName, 80, "Le prénom est obligatoire.");
        String last = required(lastName, 80, "Le nom est obligatoire.");
        String mail = required(email, 150, "L'adresse e-mail est obligatoire.");
        if (!mail.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw new ValidationException("L'adresse e-mail est invalide.");
        }
        if (password == null || password.isBlank()) throw new ValidationException("Le mot de passe est obligatoire.");
        String license = required(licenseNumber, 60, "Le numéro de licence est obligatoire.");
        String specialtyValue = required(specialty, 120, "La spécialité est obligatoire.");
        String phoneValue = optional(phone, 30, "Le numéro de téléphone est trop long.");
        String clinicValue = optional(clinicAddress, 255, "L'adresse de la clinique est trop longue.");
        try {
            return jdbc.inTransaction(connection -> {
                User created = users.create(new User(null, first, last, mail, PasswordHasher.hash(password), phoneValue,
                        UserRole.VETERINARIAN, false, null));
                veterinarians.create(new VeterinarianProfile(created.id(), license, specialtyValue, clinicValue, false));
                return created;
            });
        } catch (RuntimeException failure) {
            if (isConstraintViolation(failure)) {
                throw new ConflictException("L'adresse e-mail ou le numéro de licence est déjà utilisé.");
            }
            throw failure;
        }
    }

    /** Updates only veterinarian profile fields; account activation remains controlled by users.active. */
    public VeterinarianProfile updateVeterinarianProfile(long userId, String licenseNumber, String specialty,
                                                           String clinicAddress, boolean available) {
        requirePositiveId(userId);
        User user = findUser(userId);
        if (user.role() != UserRole.VETERINARIAN) throw new EntityNotFoundException("Profil vétérinaire introuvable.");
        String license = required(licenseNumber, 60, "Le numéro de licence est obligatoire.");
        String specialtyValue = required(specialty, 120, "La spécialité est obligatoire.");
        String clinicValue = optional(clinicAddress, 255, "L'adresse de la clinique est trop longue.");
        if (available && !user.active()) throw new ConflictException("Un compte vétérinaire inactif ne peut pas être disponible.");
        try {
            return veterinarians.update(new VeterinarianProfile(userId, license, specialtyValue, clinicValue, available))
                    .orElseThrow(() -> new EntityNotFoundException("Profil vétérinaire introuvable."));
        } catch (RuntimeException failure) {
            if (isConstraintViolation(failure)) throw new ConflictException("Le numéro de licence est déjà utilisé.");
            throw failure;
        }
    }

    public List<LostFoundReport> findPendingLostFoundReports() {
        return lostFoundReports.findPendingModeration();
    }

    public List<AdoptionListing> findPendingAdoptionListings() {
        return adoptions.findPendingModeration();
    }

    public boolean moderateAdoptionListing(long listingId, String decision, String reason, long administratorId) {
        requirePositiveId(listingId);
        requirePositiveId(administratorId);
        ModerationStatus status;
        try { status = ModerationStatus.valueOf(decision == null ? "" : decision.strip().toUpperCase()); }
        catch (IllegalArgumentException ex) { throw new ValidationException("La décision doit être APPROVED ou REJECTED."); }
        return adoptions.moderate(listingId, status, reason, administratorId);
    }

    public boolean moderateLostFoundReport(long reportId, String decision, String reason, long administratorId) {
        if (reportId <= 0 || administratorId <= 0) {
            throw new ValidationException("Les identifiants du signalement et de l'administrateur doivent être positifs.");
        }
        com.pawcare.model.ModerationStatus moderationStatus;
        try {
            moderationStatus = com.pawcare.model.ModerationStatus.valueOf(
                    decision == null ? "" : decision.strip().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new ValidationException("La décision doit être APPROVED ou REJECTED.");
        }
        return lostFoundReports.moderate(reportId, moderationStatus, reason, administratorId);
    }

    private static void requirePositiveId(long userId) {
        if (userId <= 0) throw new ValidationException("L'identifiant utilisateur doit être positif.");
    }

    private static String required(String value, int maxLength, String message) {
        if (value == null || value.isBlank() || value.strip().length() > maxLength) throw new ValidationException(message);
        return value.strip();
    }

    private static String optional(String value, int maxLength, String message) {
        if (value == null || value.isBlank()) return null;
        return required(value, maxLength, message);
    }

    private static boolean isConstraintViolation(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof SQLException sql && sql.getSQLState() != null
                    && sql.getSQLState().startsWith("23")) return true;
        }
        return false;
    }
}
