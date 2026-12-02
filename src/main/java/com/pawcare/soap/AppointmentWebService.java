package com.pawcare.soap;

import com.pawcare.config.DatabaseConfig;
import com.pawcare.dao.AnimalDao;
import com.pawcare.dao.AppointmentDao;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.dao.UserDao;
import com.pawcare.dao.VeterinarianProfileDao;
import com.pawcare.exception.ApiException;
import com.pawcare.exception.BusinessException;
import com.pawcare.model.Animal;
import com.pawcare.model.Appointment;
import com.pawcare.model.AppointmentStatus;
import com.pawcare.model.User;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.UserRole;
import com.pawcare.service.AppointmentService;
import jakarta.annotation.Resource;
import jakarta.jws.WebMethod;
import jakarta.jws.WebParam;
import jakarta.jws.WebResult;
import jakarta.jws.WebService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.xml.ws.WebServiceContext;
import jakarta.xml.ws.handler.MessageContext;
import jakarta.xml.ws.soap.SOAPFaultException;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** SOAP endpoints for the documented appointment workflows. */
@WebService(
        serviceName = "AppointmentService",
        portName = "AppointmentPort",
        targetNamespace = "http://soap.pawcare.com/"
)
public class AppointmentWebService {

    @Resource
    private WebServiceContext wsContext;

    private final AppointmentService appointmentService;
    private final AppointmentDao appointments;
    private final AnimalDao animals;
    private final UserDao users;
    private final VeterinarianProfileDao veterinarianProfiles;

    public AppointmentWebService() {
        this(new JdbcExecutor(DatabaseConfig::getConnection));
    }

    private AppointmentWebService(JdbcExecutor jdbc) {
        this(jdbc, new AppointmentDao(jdbc), new AnimalDao(jdbc), new UserDao(jdbc),
                new VeterinarianProfileDao(jdbc));
    }

    AppointmentWebService(JdbcExecutor jdbc, AppointmentDao appointmentDao, AnimalDao animalDao,
                          UserDao userDao, VeterinarianProfileDao veterinarianProfileDao) {
        Objects.requireNonNull(jdbc, "jdbc");
        this.appointments = Objects.requireNonNull(appointmentDao, "appointmentDao");
        this.animals = Objects.requireNonNull(animalDao, "animalDao");
        this.users = Objects.requireNonNull(userDao, "userDao");
        this.veterinarianProfiles = Objects.requireNonNull(veterinarianProfileDao, "veterinarianProfileDao");
        this.appointmentService = new AppointmentService(jdbc, appointmentDao);
    }

    /** Compatibility operation retained from the SOAP bootstrap. */
    @WebMethod(operationName = "ping")
    @WebResult(name = "pingResult")
    public String ping() {
        return "PawCare AppointmentWebService is alive";
    }

    /** Compatibility operation retained for authenticated identity diagnostics. */
    @WebMethod(operationName = "whoAmI")
    @WebResult(name = "identity")
    public String whoAmI() {
        AuthenticatedUser user = getAuthenticatedUser();
        return "userId=" + user.userId() + ", role=" + user.role().name();
    }

    @WebMethod(operationName = "requestAppointment")
    @WebResult(name = "appointment")
    public AppointmentSoapResponse requestAppointment(
            @WebParam(name = "animalId") long animalId,
            @WebParam(name = "veterinarianId") long selectedVeterinarianId,
            @WebParam(name = "scheduledAt") String scheduledAt,
            @WebParam(name = "reason") String reason) {
        return call(() -> {
            if (animalId <= 0 || selectedVeterinarianId <= 0) {
                throw SoapFaultHelper.clientFault("Les identifiants de l'animal et du vétérinaire doivent être positifs.");
            }
            if (reason == null || reason.isBlank() || reason.length() > 255) {
                throw SoapFaultHelper.clientFault("Le motif du rendez-vous est obligatoire et limité à 255 caractères.");
            }
            LocalDateTime scheduled = parseDateTime(scheduledAt);
            AuthenticatedUser owner = authenticatedAs(UserRole.OWNER);
            Animal animal = animals.findById(animalId)
                    .orElseThrow(() -> SoapFaultHelper.clientFault("Animal introuvable."));
            if (animal.ownerId() != owner.userId()) {
                throw SoapFaultHelper.forbiddenFault("Cet animal n'appartient pas au propriétaire authentifié.");
            }
            if (!animal.active()) {
                throw SoapFaultHelper.clientFault("Un rendez-vous ne peut être demandé que pour un animal actif.");
            }
            User vetAccount = users.findById(selectedVeterinarianId)
                    .filter(user -> user.active() && user.role() == UserRole.VETERINARIAN)
                    .orElseThrow(() -> SoapFaultHelper.clientFault("Le vétérinaire sélectionné est indisponible."));
            var profile = veterinarianProfiles.findByUserId(vetAccount.id())
                    .filter(veterinarianProfile -> veterinarianProfile.available())
                    .orElseThrow(() -> SoapFaultHelper.clientFault("Le vétérinaire sélectionné est indisponible."));
            Appointment created = appointmentService.create(new Appointment(null, animal.id(), owner.userId(),
                    profile.userId(), scheduled, reason, AppointmentStatus.PENDING, null, null, null));
            return new AppointmentSoapResponse(created);
        });
    }

    @WebMethod(operationName = "getOwnerAppointments")
    @WebResult(name = "appointments")
    public AppointmentSoapResponse[] getOwnerAppointments() {
        return call(() -> {
            AuthenticatedUser owner = authenticatedAs(UserRole.OWNER);
            return responses(appointmentService.findByOwnerId(owner.userId()));
        });
    }

    @WebMethod(operationName = "getVetAppointments")
    @WebResult(name = "appointments")
    public AppointmentSoapResponse[] getVetAppointments() {
        return call(() -> {
            AuthenticatedUser veterinarian = authenticatedAs(UserRole.VETERINARIAN);
            requireVeterinarianProfile(veterinarian.userId());
            return responses(appointmentService.findByVeterinarianId(veterinarian.userId()));
        });
    }

    @WebMethod(operationName = "acceptAppointment")
    @WebResult(name = "accepted")
    public boolean acceptAppointment(@WebParam(name = "appointmentId") long appointmentId) {
        return call(() -> {
            AuthenticatedUser veterinarian = authenticatedAs(UserRole.VETERINARIAN);
            requireAssignedVeterinarian(appointmentId, veterinarian.userId());
            return appointmentService.accept(appointmentId);
        });
    }

    @WebMethod(operationName = "rejectAppointment")
    @WebResult(name = "rejected")
    public boolean rejectAppointment(@WebParam(name = "appointmentId") long appointmentId,
                                     @WebParam(name = "rejectionReason") String rejectionReason) {
        return call(() -> {
            AuthenticatedUser veterinarian = authenticatedAs(UserRole.VETERINARIAN);
            requireAssignedVeterinarian(appointmentId, veterinarian.userId());
            return appointmentService.reject(appointmentId, rejectionReason);
        });
    }

    /** Owner or assigned veterinarian may cancel, with the service applying the owner 24-hour rule. */
    @WebMethod(operationName = "cancelAppointment")
    @WebResult(name = "cancelled")
    public boolean cancelAppointment(@WebParam(name = "appointmentId") long appointmentId) {
        return call(() -> {
            AuthenticatedUser actor = getAuthenticatedUser();
            verifyCurrentAccount(actor);
            Appointment appointment = appointmentService.findById(appointmentId);
            if (actor.role() == UserRole.OWNER) {
                if (appointment.ownerId() != actor.userId()) {
                    throw SoapFaultHelper.forbiddenFault("Ce rendez-vous n'appartient pas au propriétaire authentifié.");
                }
                return appointmentService.cancelByOwner(appointmentId);
            }
            if (actor.role() == UserRole.VETERINARIAN) {
                requireVeterinarianProfile(actor.userId());
                if (appointment.veterinarianId() != actor.userId()) {
                    throw SoapFaultHelper.forbiddenFault("Ce rendez-vous n'est pas attribué au vétérinaire authentifié.");
                }
                return appointmentService.cancelByVeterinarian(appointmentId);
            }
            throw SoapFaultHelper.forbiddenFault("Cette opération est réservée au propriétaire ou au vétérinaire assigné.");
        });
    }

    private void requireAssignedVeterinarian(long appointmentId, long veterinarianId) {
        requireVeterinarianProfile(veterinarianId);
        Appointment appointment = appointmentService.findById(appointmentId);
        if (appointment.veterinarianId() != veterinarianId) {
            throw SoapFaultHelper.forbiddenFault("Ce rendez-vous n'est pas attribué au vétérinaire authentifié.");
        }
    }

    private void requireVeterinarianProfile(long userId) {
        if (veterinarianProfiles.findByUserId(userId).isEmpty()) {
            throw SoapFaultHelper.forbiddenFault("Le profil vétérinaire authentifié est introuvable.");
        }
    }

    private AuthenticatedUser authenticatedAs(UserRole role) {
        AuthenticatedUser identity = getAuthenticatedUser();
        if (identity.role() != role) {
            throw SoapFaultHelper.forbiddenFault("Cette opération n'est pas autorisée pour ce rôle.");
        }
        User current = verifyCurrentAccount(identity);
        if (current.role() != role) {
            throw SoapFaultHelper.forbiddenFault("Le rôle du compte ne permet pas cette opération.");
        }
        return identity;
    }

    private User verifyCurrentAccount(AuthenticatedUser identity) {
        User current = users.findById(identity.userId())
                .orElseThrow(() -> SoapFaultHelper.unauthorizedFault("Le compte authentifié n'existe plus."));
        if (!current.active()) {
            throw SoapFaultHelper.forbiddenFault("Le compte authentifié est désactivé.");
        }
        if (current.role() != identity.role()) {
            throw SoapFaultHelper.forbiddenFault("Le rôle du compte a changé; reconnectez-vous.");
        }
        return current;
    }

    private AuthenticatedUser getAuthenticatedUser() {
        if (wsContext == null) {
            throw SoapFaultHelper.unauthorizedFault("Contexte SOAP indisponible.");
        }
        MessageContext messageContext = wsContext.getMessageContext();
        HttpServletRequest request = (HttpServletRequest) messageContext.get(MessageContext.SERVLET_REQUEST);
        if (request == null) {
            throw SoapFaultHelper.unauthorizedFault("Requête HTTP inaccessible depuis le contexte SOAP.");
        }
        Object identity = request.getAttribute(AuthFilter.AUTHENTICATED_USER_ATTR);
        if (identity instanceof AuthenticatedUser authenticatedUser) return authenticatedUser;
        throw SoapFaultHelper.unauthorizedFault("Authentification requise pour cette opération SOAP.");
    }

    private static LocalDateTime parseDateTime(String raw) {
        if (raw == null || raw.isBlank()) {
            throw SoapFaultHelper.clientFault("La date du rendez-vous est obligatoire.");
        }
        try {
            return LocalDateTime.parse(raw);
        } catch (DateTimeParseException ex) {
            throw SoapFaultHelper.clientFault("La date du rendez-vous doit être ISO-8601, par exemple 2026-06-15T14:30:00.");
        }
    }

    private static AppointmentSoapResponse[] responses(List<Appointment> appointments) {
        return appointments.stream().map(AppointmentSoapResponse::new).toArray(AppointmentSoapResponse[]::new);
    }

    private static <T> T call(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (SOAPFaultException fault) {
            throw fault;
        } catch (BusinessException | ApiException failure) {
            throw SoapFaultHelper.clientFault(failure.getMessage());
        } catch (RuntimeException failure) {
            throw SoapFaultHelper.serverFault("Une erreur interne est survenue lors du traitement du rendez-vous.");
        }
    }
}
