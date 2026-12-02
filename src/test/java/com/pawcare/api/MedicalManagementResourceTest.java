package com.pawcare.api;

import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.ApiException;
import com.pawcare.model.AppointmentStatus;
import com.pawcare.security.AuthFilter;
import com.pawcare.security.AuthenticatedUser;
import com.pawcare.security.UserRole;
import com.pawcare.service.CatalogXmlService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** REST authorization tests backed by JDBC proxies, not a live MySQL server. */
class MedicalManagementResourceTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 4, 5, 12, 30);

    @Test
    void ownerCanReadOwnMedicalRecordButCannotReadAnotherOwnersOrWrite() {
        FakeDb db = new FakeDb();
        db.seedAnimal(41, 7);
        db.seedMedicalRecord(51, 41);
        MedicalManagementResource resource = resource(db);

        var result = resource.getMedicalRecord(request(7, UserRole.OWNER), 41);
        assertEquals(51L, result.id());
        assertEquals(41L, result.animalId());
        assertThrows(ApiException.class,
                () -> resource.getMedicalRecord(request(8, UserRole.OWNER), 41));
        assertThrows(ApiException.class,
                () -> resource.updateMedicalRecord(request(7, UserRole.OWNER), 41,
                        new MedicalManagementResource.MedicalRecordRequest("x", null, null)));
        assertThrows(ApiException.class,
                () -> resource.createVaccination(request(7, UserRole.OWNER), 41,
                        new MedicalManagementResource.VaccinationRequest("RABIES", "Rabies",
                                "2026-04-05", null, null)));
        assertThrows(ApiException.class,
                () -> resource.createTreatment(request(7, UserRole.OWNER), 41,
                        new MedicalManagementResource.TreatmentRequest(null, "Diagnosis", "Medicine", null, null)));
    }

    @Test
    void veterinarianNeedsProfileAndAppointmentOrRecordedCareForAnimal() {
        FakeDb db = new FakeDb();
        db.seedAnimal(41, 7);
        db.seedMedicalRecord(51, 41);
        db.seedVeterinarian(12);
        MedicalManagementResource resource = resource(db);

        assertThrows(ApiException.class,
                () -> resource.getMedicalRecord(request(12, UserRole.VETERINARIAN), 41));
        db.seedAppointment(61, 41, 12, AppointmentStatus.ACCEPTED);
        assertEquals(51L, resource.getMedicalRecord(request(12, UserRole.VETERINARIAN), 41).id());
    }

    @Test
    void veterinarianWithoutVerifiedCareCannotCreateVaccinationOrTreatment() {
        FakeDb db = new FakeDb();
        db.seedAnimal(41, 7);
        db.seedMedicalRecord(51, 41);
        db.seedVeterinarian(12);
        MedicalManagementResource resource = resource(db);

        ApiException vaccinationDenied = assertThrows(ApiException.class, () -> resource.createVaccination(
                request(12, UserRole.VETERINARIAN), 41,
                new MedicalManagementResource.VaccinationRequest("RABIES", "Rabies", "2026-04-05", null, null)));
        ApiException treatmentDenied = assertThrows(ApiException.class, () -> resource.createTreatment(
                request(12, UserRole.VETERINARIAN), 41,
                new MedicalManagementResource.TreatmentRequest(null, "Diagnosis", "Medicine", null, null)));

        assertEquals(403, vaccinationDenied.getStatus());
        assertEquals(403, treatmentDenied.getStatus());
        assertTrue(db.sql.stream().noneMatch(sql -> sql.startsWith("INSERT INTO vaccinations")
                || sql.startsWith("INSERT INTO treatments")));
    }

    @Test
    void veterinarianWithAcceptedAppointmentCanCreateVaccinationAndTreatment() {
        FakeDb db = new FakeDb();
        db.seedAnimal(41, 7);
        db.seedMedicalRecord(51, 41);
        db.seedVeterinarian(12);
        db.seedAppointment(61, 41, 12, AppointmentStatus.ACCEPTED);
        MedicalManagementResource resource = resource(db);

        var vaccination = resource.createVaccination(request(12, UserRole.VETERINARIAN), 41,
                new MedicalManagementResource.VaccinationRequest("RABIES", "Rabies", "2026-04-05", null, null));
        var treatment = resource.createTreatment(request(12, UserRole.VETERINARIAN), 41,
                new MedicalManagementResource.TreatmentRequest(null, "Diagnosis", "Medicine", null, null));

        assertEquals(201, vaccination.getStatus());
        assertEquals(201, treatment.getStatus());
        assertTrue(db.sql.stream().anyMatch(sql -> sql.startsWith("INSERT INTO vaccinations")));
        assertTrue(db.sql.stream().anyMatch(sql -> sql.startsWith("INSERT INTO treatments")));
    }

    @Test
    void veterinarianWithAcceptedAppointmentCanCreateInitialMedicalRecord() {
        FakeDb db = new FakeDb();
        db.seedAnimal(41, 7);
        db.seedVeterinarian(12);
        db.seedAppointment(61, 41, 12, AppointmentStatus.ACCEPTED);
        MedicalManagementResource resource = resource(db);

        var response = resource.createMedicalRecord(request(12, UserRole.VETERINARIAN), 41,
                new MedicalManagementResource.MedicalRecordRequest("Pollen", "None", null));

        assertEquals(201, response.getStatus());
        assertEquals(41L, ((MedicalManagementResource.MedicalRecordResponse) response.getEntity()).animalId());
        assertTrue(db.sql.stream().anyMatch(sql -> sql.startsWith("INSERT INTO medical_records")));
    }

    @Test
    void medicalRecordCreationRejectsOwnersUnrelatedVeterinariansAndDuplicates() {
        FakeDb db = new FakeDb();
        db.seedAnimal(41, 7);
        db.seedVeterinarian(12);
        db.seedAppointment(61, 41, 12, AppointmentStatus.ACCEPTED);
        MedicalManagementResource resource = resource(db);
        var body = new MedicalManagementResource.MedicalRecordRequest(null, null, null);

        assertEquals(403, assertThrows(ApiException.class,
                () -> resource.createMedicalRecord(request(7, UserRole.OWNER), 41, body)).getStatus());
        assertEquals(403, assertThrows(ApiException.class,
                () -> resource.createMedicalRecord(request(13, UserRole.VETERINARIAN), 41, body)).getStatus());
        assertEquals(201, resource.createMedicalRecord(request(12, UserRole.VETERINARIAN), 41, body).getStatus());
        assertEquals(409, assertThrows(ApiException.class,
                () -> resource.createMedicalRecord(request(12, UserRole.VETERINARIAN), 41, body)).getStatus());
    }

    @Test
    void adminAndUnauthenticatedCallerCannotAccessMedicalData() {
        FakeDb db = new FakeDb();
        db.seedAnimal(41, 7);
        MedicalManagementResource resource = resource(db);

        assertThrows(ApiException.class,
                () -> resource.getMedicalRecord(request(1, UserRole.ADMIN), 41));
        assertThrows(ApiException.class,
                () -> resource.getMedicalRecord(requestWithoutIdentity(), 41));
    }

    @Test
    void vaccinationDateValidationIsReturnedAsBadRequest() {
        FakeDb db = new FakeDb();
        db.seedAnimal(41, 7);
        db.seedMedicalRecord(51, 41);
        db.seedVeterinarian(12);
        db.seedAppointment(61, 41, 12, AppointmentStatus.ACCEPTED);
        MedicalManagementResource resource = resource(db);

        ApiException invalid = assertThrows(ApiException.class, () -> resource.createVaccination(
                request(12, UserRole.VETERINARIAN), 41,
                new MedicalManagementResource.VaccinationRequest("RABIES", "Rabies", "bad-date", null, null)));
        assertEquals(400, invalid.getStatus());
        ApiException invalidReminder = assertThrows(ApiException.class, () -> resource.createVaccination(
                request(12, UserRole.VETERINARIAN), 41,
                new MedicalManagementResource.VaccinationRequest("RABIES", "Rabies",
                        "2026-04-05", "2026-04-05", null)));
        assertEquals(400, invalidReminder.getStatus());
        assertTrue(db.sql.stream().noneMatch(sql -> sql.startsWith("INSERT INTO vaccinations")));
    }

    private static MedicalManagementResource resource(FakeDb db) {
        return new MedicalManagementResource(new JdbcExecutor(db::connection), new CatalogXmlService());
    }

    private static HttpServletRequest request(long id, UserRole role) {
        return proxy(HttpServletRequest.class, (method, args) -> {
            if (method.equals("getAttribute") && AuthFilter.AUTHENTICATED_USER_ATTR.equals(args[0])) {
                return new AuthenticatedUser(id, role);
            }
            return defaultValue(methodReturn(method));
        });
    }

    private static HttpServletRequest requestWithoutIdentity() {
        return proxy(HttpServletRequest.class, (method, args) -> defaultValue(methodReturn(method)));
    }

    private static final class FakeDb {
        private final Map<Long, LinkedHashMap<String, Object>> animals = new LinkedHashMap<>();
        private final Map<Long, LinkedHashMap<String, Object>> records = new LinkedHashMap<>();
        private final Map<Long, LinkedHashMap<String, Object>> vets = new LinkedHashMap<>();
        private final Map<Long, LinkedHashMap<String, Object>> appointments = new LinkedHashMap<>();
        private final Map<Long, LinkedHashMap<String, Object>> vaccinations = new LinkedHashMap<>();
        private final Map<Long, LinkedHashMap<String, Object>> treatments = new LinkedHashMap<>();
        private final List<String> sql = new ArrayList<>();
        private long nextVaccinationId = 100;
        private long nextTreatmentId = 200;
        private long generatedId;

        void seedAnimal(long id, long owner) {
            LinkedHashMap<String, Object> row = new LinkedHashMap<>();
            row.put("id", id); row.put("owner_id", owner); row.put("name", "Milo");
            row.put("species_code", "DOG"); row.put("breed_code", "LABRADOR");
            row.put("birth_date", Date.valueOf(LocalDate.of(2020, 1, 2))); row.put("sex", "MALE");
            row.put("weight_kg", null); row.put("active", true); row.put("created_at", Timestamp.valueOf(NOW));
            animals.put(id, row);
        }

        void seedMedicalRecord(long id, long animalId) {
            LinkedHashMap<String, Object> row = new LinkedHashMap<>();
            row.put("id", id); row.put("animal_id", animalId); row.put("allergies", "Pollen");
            row.put("chronic_conditions", null); row.put("blood_group", null); row.put("updated_at", Timestamp.valueOf(NOW));
            records.put(id, row);
        }

        void seedVeterinarian(long id) {
            LinkedHashMap<String, Object> row = new LinkedHashMap<>();
            row.put("user_id", id); row.put("license_number", "VET-12"); row.put("specialty", "General");
            row.put("clinic_address", null); row.put("available", true); vets.put(id, row);
        }

        void seedAppointment(long id, long animalId, long vetId, AppointmentStatus status) {
            LinkedHashMap<String, Object> row = new LinkedHashMap<>();
            row.put("id", id); row.put("animal_id", animalId); row.put("owner_id", 7L);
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
                if (method.equals("getAutoCommit")) return true;
                return defaultValue(methodReturn(method));
            });
        }

        PreparedStatement statement(String query) {
            Map<Integer, Object> values = new LinkedHashMap<>();
            return proxy(PreparedStatement.class, (method, args) -> {
                if (method.equals("setNull")) { values.put((Integer) args[0], null); return null; }
                if (method.startsWith("set")) { values.put((Integer) args[0], args[1]); return null; }
                if (method.equals("executeQuery")) return resultSet(select(query, values));
                if (method.equals("executeUpdate")) return update(query, values);
                if (method.equals("getGeneratedKeys")) {
                    LinkedHashMap<String, Object> key = new LinkedHashMap<>(); key.put("id", generatedId);
                    return resultSet(List.of(key));
                }
                if (method.equals("close")) return null;
                return defaultValue(methodReturn(method));
            });
        }

        int update(String query, Map<Integer, Object> values) {
            if (query.startsWith("INSERT INTO medical_records")) {
                generatedId = 50L + records.size();
                LinkedHashMap<String, Object> row = new LinkedHashMap<>();
                row.put("id", generatedId); row.put("animal_id", values.get(1));
                row.put("allergies", values.get(2)); row.put("chronic_conditions", values.get(3));
                row.put("blood_group", values.get(4)); row.put("updated_at", Timestamp.valueOf(NOW));
                records.put(generatedId, row); return 1;
            }
            if (query.startsWith("INSERT INTO vaccinations")) {
                generatedId = nextVaccinationId++;
                LinkedHashMap<String, Object> row = new LinkedHashMap<>();
                row.put("id", generatedId); row.put("medical_record_id", values.get(1));
                row.put("veterinarian_id", values.get(2)); row.put("vaccine_code", values.get(3));
                row.put("vaccine_name", values.get(4)); row.put("administered_date", values.get(5));
                row.put("next_due_date", values.get(6)); row.put("batch_number", values.get(7));
                vaccinations.put(generatedId, row); return 1;
            }
            if (query.startsWith("INSERT INTO treatments")) {
                generatedId = nextTreatmentId++;
                LinkedHashMap<String, Object> row = new LinkedHashMap<>();
                row.put("id", generatedId); row.put("medical_record_id", values.get(1));
                row.put("veterinarian_id", values.get(2)); row.put("appointment_id", values.get(3));
                row.put("treatment_date", Timestamp.valueOf(NOW)); row.put("diagnosis", values.get(4));
                row.put("medication", values.get(5)); row.put("dosage", values.get(6));
                row.put("clinical_notes", values.get(7));
                treatments.put(generatedId, row); return 1;
            }
            return 0;
        }

        List<LinkedHashMap<String, Object>> select(String query, Map<Integer, Object> values) {
            List<LinkedHashMap<String, Object>> result = new ArrayList<>();
            if (query.contains("FROM animals WHERE id = ?")) addById(result, animals, values.get(1));
            else if (query.contains("FROM vaccinations WHERE id = ?")) addById(result, vaccinations, values.get(1));
            else if (query.contains("FROM treatments WHERE id = ?")) addById(result, treatments, values.get(1));
            else if (query.contains("FROM medical_records WHERE id = ?")) addById(result, records, values.get(1));
            else if (query.contains("FROM medical_records WHERE animal_id = ?")) {
                long animal = ((Number) values.get(1)).longValue();
                records.values().stream().filter(r -> ((Number) r.get("animal_id")).longValue() == animal)
                        .forEach(r -> result.add(new LinkedHashMap<>(r)));
            } else if (query.contains("FROM veterinarian_profiles WHERE user_id = ?"))
                addById(result, vets, values.get(1));
            else if (query.contains("FROM appointments WHERE veterinarian_id = ?")) {
                long vetId = ((Number) values.get(1)).longValue();
                appointments.values().stream().filter(a -> ((Number) a.get("veterinarian_id")).longValue() == vetId)
                        .forEach(a -> result.add(new LinkedHashMap<>(a)));
            } else if (query.contains("FROM vaccinations v")) {
                long animal = ((Number) values.get(1)).longValue();
                long recordId = records.values().stream().filter(r -> ((Number) r.get("animal_id")).longValue() == animal)
                        .map(r -> ((Number) r.get("id")).longValue()).findFirst().orElse(-1L);
                vaccinations.values().stream().filter(v -> ((Number) v.get("medical_record_id")).longValue() == recordId)
                        .forEach(v -> result.add(new LinkedHashMap<>(v)));
            } else if (query.contains("FROM treatments")) {
                long recordId = ((Number) values.get(1)).longValue();
                treatments.values().stream().filter(t -> ((Number) t.get("medical_record_id")).longValue() == recordId)
                        .forEach(t -> result.add(new LinkedHashMap<>(t)));
            }
            return result;
        }

        ResultSet resultSet(List<LinkedHashMap<String, Object>> rows) {
            AtomicInteger cursor = new AtomicInteger(-1); AtomicBoolean wasNull = new AtomicBoolean();
            return proxy(ResultSet.class, (method, args) -> {
                if (method.equals("next")) return cursor.incrementAndGet() < rows.size();
                if (method.equals("close")) return null;
                if (method.equals("wasNull")) return wasNull.get();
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

        private static void addById(List<LinkedHashMap<String, Object>> into,
                                    Map<Long, LinkedHashMap<String, Object>> from, Object id) {
            LinkedHashMap<String, Object> row = from.get(((Number) id).longValue());
            if (row != null) into.add(new LinkedHashMap<>(row));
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
