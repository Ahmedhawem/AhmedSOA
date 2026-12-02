# PawCare — Diagramme de classes conceptuel

## 1. Modèle conceptuel complet

Le modèle conceptuel intègre :
- **Une hiérarchie d'héritage utilisateur** (`User` → `Owner`, `Veterinarian`, `Admin`) portant les attributs et méthodes propres à chaque rôle ;
- **Les entités métier des 4 modules** (Soins vétérinaires, Adoption, Perdus/Retrouvés, Modération) avec leurs méthodes essentielles et multiplicités ;
- **Les classes du référentiel XML** (`<<XML / XSD>>`) exploitées via JAXP/XPath.

```mermaid
classDiagram
    class User {
        <<abstract>>
        +Long id
        +String firstName
        +String lastName
        +String email
        +String passwordHash
        +String phone
        +UserRole role
        +boolean active
        +LocalDateTime createdAt
        +authenticate(String rawPassword) boolean
        +activate() void
        +deactivate() void
    }

    class Owner {
        +addAnimal(Animal animal) void
        +publishAdoption(AdoptionListing listing) void
        +submitAdoptionRequest(AdoptionListing listing, String message) AdoptionRequest
        +declareLostFound(LostFoundReport report) void
    }

    class Veterinarian {
        +String licenseNumber
        +String specialty
        +String clinicAddress
        +boolean available
        +acceptAppointment(Appointment appt) void
        +rejectAppointment(Appointment appt, String reason) void
        +recordVaccination(MedicalRecord record, Vaccination v) void
        +recordTreatment(MedicalRecord record, Treatment t) void
    }

    class Admin {
        +manageUserStatus(User user, boolean active) void
        +approveAdoption(AdoptionListing listing) void
        +rejectAdoption(AdoptionListing listing, String reason) void
        +approveReport(LostFoundReport report) void
        +rejectReport(LostFoundReport report, String reason) void
    }

    class UserRole {
        <<enumeration>>
        OWNER
        VETERINARIAN
        ADMIN
    }

    class Animal {
        +Long id
        +String name
        +String speciesCode
        +String breedCode
        +LocalDate birthDate
        +String sex
        +Double weightKg
        +boolean active
        +transferOwnership(Owner newOwner) void
        +archive() void
    }

    class MedicalRecord {
        +Long id
        +String allergies
        +String chronicConditions
        +String bloodGroup
        +LocalDateTime updatedAt
        +updateClinicalSummary(String allergies, String conditions) void
    }

    class Vaccination {
        +Long id
        +String vaccineCode
        +String vaccineName
        +LocalDate administeredDate
        +LocalDate nextDueDate
        +String batchNumber
        +isDue(LocalDate referenceDate) boolean
    }

    class Treatment {
        +Long id
        +LocalDateTime treatmentDate
        +String diagnosis
        +String medication
        +String dosage
        +String clinicalNotes
        +isValid() boolean
    }

    class Appointment {
        +Long id
        +LocalDateTime scheduledAt
        +String reason
        +AppointmentStatus status
        +String rejectionReason
        +LocalDateTime createdAt
        +LocalDateTime updatedAt
        +accept() void
        +reject(String reason) void
        +cancel(User actor, LocalDateTime now) void
        +complete() void
    }

    class AppointmentStatus {
        <<enumeration>>
        PENDING
        ACCEPTED
        REJECTED
        CANCELLED
        COMPLETED
    }

    class AdoptionListing {
        +Long id
        +String title
        +String animalName
        +String speciesCode
        +String breedCode
        +Integer ageMonths
        +String sex
        +String description
        +String city
        +String photoPath
        +AdoptionStatus adoptionStatus
        +ModerationStatus moderationStatus
        +String moderationReason
        +LocalDateTime moderatedAt
        +LocalDateTime createdAt
        +isPubliclyVisible() boolean
        +markAdopted() void
        +cancel() void
        +moderate(ModerationStatus decision, String reason, Admin admin) void
    }

    class AdoptionRequest {
        +Long id
        +String motivationMessage
        +RequestStatus status
        +String responseNote
        +LocalDateTime createdAt
        +LocalDateTime updatedAt
        +accept(String note) void
        +reject(String note) void
        +cancel() void
    }

    class LostFoundReport {
        +Long id
        +ReportType reportType
        +String animalName
        +String speciesCode
        +String breedCode
        +String description
        +String photoPath
        +LocalDate eventDate
        +String location
        +String contactPhone
        +ReportStatus status
        +ModerationStatus moderationStatus
        +String moderationReason
        +LocalDateTime moderatedAt
        +LocalDateTime createdAt
        +isPubliclyVisible() boolean
        +updateStatus(ReportStatus nextStatus) void
        +moderate(ModerationStatus decision, String reason, Admin admin) void
    }

    class AdoptionStatus {
        <<enumeration>>
        AVAILABLE
        ADOPTED
        CANCELLED
    }

    class RequestStatus {
        <<enumeration>>
        PENDING
        ACCEPTED
        REJECTED
        CANCELLED
    }

    class ReportType {
        <<enumeration>>
        LOST
        FOUND
    }

    class ReportStatus {
        <<enumeration>>
        LOST
        FOUND
        RECOVERED
        CLOSED
    }

    class ModerationStatus {
        <<enumeration>>
        PENDING_REVIEW
        APPROVED
        REJECTED
    }

    class SpeciesCatalog {
        <<XML / XSD>>
        +String code
        +String name
        +hasBreed(String breedCode) boolean
    }

    class BreedCatalog {
        <<XML / XSD>>
        +String code
        +String name
        +String sizeCategory
    }

    class VaccineProtocol {
        <<XML / XSD>>
        +String vaccineCode
        +String name
        +int recommendedAgeWeeks
        +int boosterIntervalMonths
        +boolean mandatory
    }

    User <|-- Owner
    User <|-- Veterinarian
    User <|-- Admin
    User --> UserRole

    Owner "1" -- "0..*" Animal : possède >
    Animal "1" *-- "1" MedicalRecord : contient >
    MedicalRecord "1" *-- "0..*" Vaccination : regroupe >
    MedicalRecord "1" *-- "0..*" Treatment : regroupe >

    Veterinarian "1" -- "0..*" Vaccination : administre >
    Veterinarian "1" -- "0..*" Treatment : prescrit >

    Animal "1" -- "0..*" Appointment : concerne >
    Owner "1" -- "0..*" Appointment : demande >
    Veterinarian "1" -- "0..*" Appointment : traite >
    Appointment "0..1" -- "0..*" Treatment : aboutit à >

    Owner "1" -- "0..*" AdoptionListing : publie >
    Animal "0..1" -- "0..*" AdoptionListing : est proposé dans >
    AdoptionListing "1" *-- "0..*" AdoptionRequest : reçoit >
    Owner "1" -- "0..*" AdoptionRequest : soumet >

    Owner "1" -- "0..*" LostFoundReport : déclare >
    Admin "0..1" -- "0..*" AdoptionListing : modère >
    Admin "0..1" -- "0..*" LostFoundReport : modère >

    SpeciesCatalog "1" *-- "1..*" BreedCatalog : regroupe >
    SpeciesCatalog "1" *-- "0..*" VaccineProtocol : définit >
    Animal ..> SpeciesCatalog : référence (speciesCode)
    AdoptionListing ..> SpeciesCatalog : référence (speciesCode)
    LostFoundReport ..> SpeciesCatalog : référence (speciesCode)
```

---

## 2. Justifications de modélisation et passage au relationnel

### 2.1 Héritage `User` → `Owner`, `Veterinarian`, `Admin` et unicité de l'ID vétérinaire
- **Au niveau conceptuel** : `Owner`, `Veterinarian` et `Admin` spécialisent `User` car ils partagent l'identité et l'authentification tout en portant des responsabilités distinctes (seul `Veterinarian` possède des attributs cliniques propres : `licenseNumber`, `specialty`, `clinicAddress`, `available`).
- **Au niveau relationnel (stratégie Table-per-Subclass / clé primaire partagée)** :
  - `users` stocke tous les comptes (`id`, `role`, identifiants, état actif).
  - `veterinarian_profiles` stocke uniquement les attributs propres au vétérinaire avec **`user_id` comme clé primaire ET clé étrangère vers `users(id)`** (aucun `id` technique distinct n'est créé).
  - Ainsi, un vétérinaire possède **un identifiant unique et sans ambiguïté** (`users.id` = `veterinarian_profiles.user_id`) dans toute l'application (SQL, JDBC, REST, SOAP et Frontend).

### 2.2 Modélisation du transfert de propriété après adoption
- La relation `Animal "0..1" -- "0..*" AdoptionListing` permet deux cas d'usage réalistes :
  1. Un propriétaire publie l'un de ses animaux déjà enregistrés (`animal_id` renseigné).
  2. Un utilisateur publie un animal recueilli qui n'avait pas encore de dossier dans `animals` (`animal_id` nul).
- L'opération `Animal.transferOwnership(newOwner)` est déclenchée de manière atomique lors de `AdoptionRequest.accept()` : `animals.owner_id` passe à l'adoptant (ou une nouvelle fiche `Animal` + `MedicalRecord` est créée si `animal_id` était nul), préservant ainsi la continuité du dossier médical.

### 2.3 Référentiel XML (`SpeciesCatalog`, `BreedCatalog`, `VaccineProtocol`)
Les classes stéréotypées `<<XML / XSD>>` ne sont pas dupliquées dans MySQL : elles représentent le modèle objet extrait du document XML validé par XSD et interrogé par XPath, garantissant une source unique de vérité pour les espèces, races et recommandations vaccinales dans les Modules A, B et C.
