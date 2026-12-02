package com.pawcare.soap;

import com.pawcare.dao.AnimalDao;
import com.pawcare.dao.AppointmentDao;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.dao.UserDao;
import com.pawcare.dao.VeterinarianProfileDao;
import com.pawcare.model.AppointmentStatus;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.UserRole;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.xml.ws.WebServiceContext;
import jakarta.xml.ws.handler.MessageContext;
import jakarta.xml.ws.soap.SOAPFaultException;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** SOAP endpoint security tests backed by JDBC proxies, not live MySQL. */
class AppointmentWebServiceTest {
    private static final LocalDateTime NOW = LocalDateTime.now().plusDays(4).withNano(0);

    @Test
    void ownerListUsesTokenIdentityAndReturnsOnlySafeAppointmentView() throws Exception {
        FakeDb db = new FakeDb();
        db.seedUser(7, UserRole.OWNER);
        db.seedAppointment(51, 21, 7, 12, AppointmentStatus.PENDING);
        db.seedAppointment(52, 22, 8, 12, AppointmentStatus.PENDING);
        AppointmentWebService service = service(db, 7, UserRole.OWNER);

        AppointmentSoapResponse[] results = service.getOwnerAppointments();

        assertEquals(1, results.length);
        assertEquals(51L, results[0].getId());
        assertEquals("PENDING", results[0].getStatus());
        assertEquals(List.of("id", "animalId", "scheduledAt", "reason", "status", "rejectionReason",
                        "createdAt", "updatedAt"),
                java.util.Arrays.stream(AppointmentSoapResponse.class.getDeclaredFields())
                        .filter(field -> !java.lang.reflect.Modifier.isStatic(field.getModifiers()))
                        .map(Field::getName).toList());
        assertTrue(db.sql.stream().anyMatch(sql -> sql.contains("WHERE owner_id = ?")));
        assertTrue(db.parameters.stream().anyMatch(values -> Long.valueOf(7).equals(values.get(1))));
    }

    @Test
    void veterinarianListUsesTokenIdentityAndAssignedAppointmentsOnly() throws Exception {
        FakeDb db = new FakeDb();
        db.seedUser(12, UserRole.VETERINARIAN);
        db.seedVetProfile(12);
        db.seedAppointment(51, 21, 7, 12, AppointmentStatus.PENDING);
        db.seedAppointment(52, 22, 8, 13, AppointmentStatus.PENDING);
        AppointmentWebService service = service(db, 12, UserRole.VETERINARIAN);

        AppointmentSoapResponse[] results = service.getVetAppointments();

        assertEquals(1, results.length);
        assertEquals(51L, results[0].getId());
        assertTrue(db.parameters.stream().anyMatch(values -> Long.valueOf(12).equals(values.get(1))));
        assertTrue(db.sql.stream().anyMatch(sql -> sql.contains("WHERE veterinarian_id = ?")));
    }

    @Test
    void wrongRoleCannotInvokeOwnerOrVeterinarianOperations() throws Exception {
        AppointmentWebService service = service(new FakeDb(), 7, UserRole.VETERINARIAN);

        SOAPFaultException fault = assertThrows(SOAPFaultException.class, service::getOwnerAppointments);

        assertTrue(fault.getFault().getFaultString().contains("rôle"));
    }

    @Test
    void ownerCannotRequestAppointmentForAnotherOwnersAnimal() throws Exception {
        FakeDb db = new FakeDb();
        db.seedUser(7, UserRole.OWNER);
        db.seedAnimal(21, 8, true);
        AppointmentWebService service = service(db, 7, UserRole.OWNER);

        SOAPFaultException fault = assertThrows(SOAPFaultException.class,
                () -> service.requestAppointment(21, 12, NOW.toString(), "Consultation"));

        assertTrue(fault.getFault().getFaultString().contains("n'appartient pas"));
        assertTrue(db.sql.stream().noneMatch(sql -> sql.startsWith("INSERT INTO appointments")));
    }

    @Test
    void requestRejectsInvalidRequiredFieldsAsClientFaults() throws Exception {
        FakeDb db = new FakeDb();
        AppointmentWebService service = service(db, 7, UserRole.OWNER);

        SOAPFaultException invalidDate = assertThrows(SOAPFaultException.class,
                () -> service.requestAppointment(21, 12, "not-a-date", "Visit"));
        SOAPFaultException invalidReason = assertThrows(SOAPFaultException.class,
                () -> service.requestAppointment(21, 12, NOW.toString(), " "));

        assertTrue(invalidDate.getFault().getFaultString().contains("ISO-8601"));
        assertTrue(invalidReason.getFault().getFaultString().contains("motif"));
        assertTrue(db.sql.isEmpty());
    }

    @Test
    void veterinarianCannotAcceptAppointmentAssignedToAnotherVeterinarian() throws Exception {
        FakeDb db = new FakeDb();
        db.seedUser(12, UserRole.VETERINARIAN);
        db.seedVetProfile(12);
        db.seedAppointment(51, 21, 7, 13, AppointmentStatus.PENDING);
        AppointmentWebService service = service(db, 12, UserRole.VETERINARIAN);

        SOAPFaultException fault = assertThrows(SOAPFaultException.class, () -> service.acceptAppointment(51));

        assertTrue(fault.getFault().getFaultString().contains("attribué"));
        assertTrue(db.sql.stream().noneMatch(sql -> sql.contains("FOR UPDATE") || sql.startsWith("UPDATE appointments")));
    }

    @Test
    void ownerCannotCancelAnotherOwnersAppointment() throws Exception {
        FakeDb db = new FakeDb();
        db.seedUser(7, UserRole.OWNER);
        db.seedAppointment(51, 21, 8, 12, AppointmentStatus.PENDING);
        AppointmentWebService service = service(db, 7, UserRole.OWNER);

        SOAPFaultException fault = assertThrows(SOAPFaultException.class, () -> service.cancelAppointment(51));

        assertTrue(fault.getFault().getFaultString().contains("n'appartient pas"));
        assertTrue(db.sql.stream().noneMatch(sql -> sql.startsWith("UPDATE appointments")));
    }

    private static AppointmentWebService service(FakeDb db, long userId, UserRole role) throws Exception {
        JdbcExecutor jdbc = new JdbcExecutor(db::connection);
        AppointmentWebService service = new AppointmentWebService(jdbc, new AppointmentDao(jdbc),
                new AnimalDao(jdbc), new UserDao(jdbc), new VeterinarianProfileDao(jdbc));
        HttpServletRequest request = proxy(HttpServletRequest.class, (method, args) -> {
            if (method.equals("getAttribute") && AuthFilter.AUTHENTICATED_USER_ATTR.equals(args[0])) {
                return new AuthenticatedUser(userId, role);
            }
            return defaultValue(methodReturn(method));
        });
        Map<String, Object> contextValues = new HashMap<>();
        contextValues.put(MessageContext.SERVLET_REQUEST, request);
        MessageContext messageContext = proxy(MessageContext.class, (method, args) -> {
            if (method.equals("get")) return contextValues.get(args[0]);
            return defaultValue(methodReturn(method));
        });
        WebServiceContext context = proxy(WebServiceContext.class, (method, args) ->
                method.equals("getMessageContext") ? messageContext : defaultValue(methodReturn(method)));
        Field field = AppointmentWebService.class.getDeclaredField("wsContext");
        field.setAccessible(true);
        field.set(service, context);
        return service;
    }

    private static final class FakeDb {
        private final Map<Long, LinkedHashMap<String, Object>> users = new LinkedHashMap<>();
        private final Map<Long, LinkedHashMap<String, Object>> animals = new LinkedHashMap<>();
        private final Map<Long, LinkedHashMap<String, Object>> profiles = new LinkedHashMap<>();
        private final Map<Long, LinkedHashMap<String, Object>> appointments = new LinkedHashMap<>();
        private final List<String> sql = new ArrayList<>();
        private final List<Map<Integer, Object>> parameters = new ArrayList<>();

        void seedUser(long id, UserRole role) {
            LinkedHashMap<String, Object> row = new LinkedHashMap<>();
            row.put("id", id); row.put("first_name", "A"); row.put("last_name", "B");
            row.put("email", id + "@example.test"); row.put("password_hash", "redacted"); row.put("phone", null);
            row.put("role", role.name()); row.put("active", true); row.put("created_at", Timestamp.valueOf(NOW));
            users.put(id, row);
        }

        void seedAnimal(long id, long ownerId, boolean active) {
            LinkedHashMap<String, Object> row = new LinkedHashMap<>();
            row.put("id", id); row.put("owner_id", ownerId); row.put("name", "Milo"); row.put("species_code", "DOG");
            row.put("breed_code", "LABRADOR"); row.put("birth_date", Date.valueOf(LocalDate.of(2020, 1, 1)));
            row.put("sex", "MALE"); row.put("weight_kg", null); row.put("active", active);
            row.put("created_at", Timestamp.valueOf(NOW)); animals.put(id, row);
        }

        void seedVetProfile(long userId) {
            LinkedHashMap<String, Object> row = new LinkedHashMap<>();
            row.put("user_id", userId); row.put("license_number", "LIC-" + userId);
            row.put("specialty", "General"); row.put("clinic_address", null); row.put("available", true);
            profiles.put(userId, row);
        }

        void seedAppointment(long id, long animalId, long ownerId, long vetId, AppointmentStatus status) {
            LinkedHashMap<String, Object> row = new LinkedHashMap<>();
            row.put("id", id); row.put("animal_id", animalId); row.put("owner_id", ownerId);
            row.put("veterinarian_id", vetId); row.put("scheduled_at", Timestamp.valueOf(NOW));
            row.put("reason", "Consultation"); row.put("status", status.name()); row.put("rejection_reason", null);
            row.put("created_at", Timestamp.valueOf(NOW)); row.put("updated_at", Timestamp.valueOf(NOW));
            appointments.put(id, row);
        }

        Connection connection() {
            return proxy(Connection.class, (method, args) -> {
                if (method.equals("prepareStatement")) {
                    String query = (String) args[0]; sql.add(query); return statement(query);
                }
                if (method.equals("createStatement")) throw new AssertionError("PreparedStatement required");
                return defaultValue(methodReturn(method));
            });
        }

        PreparedStatement statement(String query) {
            Map<Integer, Object> values = new LinkedHashMap<>(); parameters.add(values);
            return proxy(PreparedStatement.class, (method, args) -> {
                if (method.startsWith("set")) { values.put((Integer) args[0], args[1]); return null; }
                if (method.equals("executeQuery")) return resultSet(select(query, values));
                return defaultValue(methodReturn(method));
            });
        }

        List<LinkedHashMap<String, Object>> select(String query, Map<Integer, Object> values) {
            List<LinkedHashMap<String, Object>> found = new ArrayList<>();
            if (query.contains("FROM users WHERE id = ?")) addById(found, users, values.get(1));
            else if (query.contains("FROM animals WHERE id = ?")) addById(found, animals, values.get(1));
            else if (query.contains("FROM veterinarian_profiles WHERE user_id = ?"))
                addById(found, profiles, values.get(1));
            else if (query.contains("FROM appointments WHERE owner_id = ?")) {
                long ownerId = ((Number) values.get(1)).longValue();
                appointments.values().stream().filter(a -> ((Number) a.get("owner_id")).longValue() == ownerId)
                        .forEach(a -> found.add(new LinkedHashMap<>(a)));
            } else if (query.contains("FROM appointments WHERE veterinarian_id = ?")) {
                long vetId = ((Number) values.get(1)).longValue();
                appointments.values().stream().filter(a -> ((Number) a.get("veterinarian_id")).longValue() == vetId)
                        .forEach(a -> found.add(new LinkedHashMap<>(a)));
            } else if (query.contains("FROM appointments WHERE id = ?")) addById(found, appointments, values.get(1));
            return found;
        }

        ResultSet resultSet(List<LinkedHashMap<String, Object>> rows) {
            AtomicInteger cursor = new AtomicInteger(-1); AtomicBoolean wasNull = new AtomicBoolean();
            return proxy(ResultSet.class, (method, args) -> {
                if (method.equals("next")) return cursor.incrementAndGet() < rows.size();
                if (method.equals("wasNull")) return wasNull.get();
                if (method.equals("close")) return null;
                if (method.startsWith("get")) {
                    LinkedHashMap<String, Object> row = rows.get(cursor.get());
                    Object value = args[0] instanceof Integer col
                            ? new ArrayList<>(row.values()).get(col - 1) : row.get((String) args[0]);
                    wasNull.set(value == null);
                    return switch (method) {
                        case "getLong" -> value == null ? 0L : ((Number) value).longValue();
                        case "getBoolean" -> Boolean.TRUE.equals(value);
                        default -> value;
                    };
                }
                return defaultValue(methodReturn(method));
            });
        }

        private static void addById(List<LinkedHashMap<String, Object>> found,
                                    Map<Long, LinkedHashMap<String, Object>> rows, Object id) {
            LinkedHashMap<String, Object> row = rows.get(((Number) id).longValue());
            if (row != null) found.add(new LinkedHashMap<>(row));
        }
    }

    @FunctionalInterface private interface Invocation { Object invoke(String method, Object[] args) throws Throwable; }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Invocation invocation) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> invocation.invoke(method.getName(), args == null ? new Object[0] : args));
    }

    private static Class<?> methodReturn(String name) {
        return switch (name) {
            case "getAutoCommit", "isClosed", "next", "wasNull", "getBoolean" -> boolean.class;
            case "executeUpdate", "getInt" -> int.class;
            case "getLong" -> long.class;
            default -> Object.class;
        };
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        return null;
    }
}
