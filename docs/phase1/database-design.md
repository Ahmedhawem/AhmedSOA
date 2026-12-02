# PawCare — Modèle relationnel (MySQL 8 / JDBC)

## 1. Conventions et décisions de conception SQL

1. **Identifiant unique des vétérinaires (sans ambiguïté de clé étrangère)** :
   - La table `veterinarian_profiles` utilise **`user_id` comme clé primaire (`PRIMARY KEY`) ET clé étrangère (`FOREIGN KEY -> users(id)`)**.
   - Elle ne possède **aucun champ `id` distinct**.
   - Toutes les tables cliniques (`appointments`, `vaccinations`, `treatments`) ont une colonne `veterinarian_id` qui référence **`veterinarian_profiles(user_id)`**.
   - Avantage double : un vétérinaire n'a qu'un seul ID dans tout le système (`users.id`), et MySQL garantit qu'aucun utilisateur non vétérinaire ne peut recevoir de rendez-vous ou prescrire un acte médical.
2. **Accès JDBC avec `PreparedStatement`** :
   - Aucune concaténation de chaîne SQL.
   - Transactions explicites (`setAutoCommit(false)` / `commit()` / `rollback()`) pour les opérations multi-tables (création vétérinaire, création animal + dossier médical, acceptation d'adoption + transfert de propriété).
3. **Moteur & Contraintes** :
   - InnoDB (`ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`).
   - Contraintes `CHECK` natives (supportées et appliquées par MySQL 8.0.16+).

---

## 2. Diagramme Entité-Association (ERD)

```mermaid
erDiagram
    USERS ||--o| VETERINARIAN_PROFILES : "user_id (PK/FK)"
    USERS ||--o{ ANIMALS : "owner_id"
    ANIMALS ||--|| MEDICAL_RECORDS : "animal_id (UNIQUE)"
    MEDICAL_RECORDS ||--o{ VACCINATIONS : "medical_record_id"
    MEDICAL_RECORDS ||--o{ TREATMENTS : "medical_record_id"
    VETERINARIAN_PROFILES ||--o{ VACCINATIONS : "veterinarian_id"
    VETERINARIAN_PROFILES ||--o{ TREATMENTS : "veterinarian_id"
    VETERINARIAN_PROFILES ||--o{ APPOINTMENTS : "veterinarian_id"
    USERS ||--o{ APPOINTMENTS : "owner_id"
    ANIMALS ||--o{ APPOINTMENTS : "animal_id"
    APPOINTMENTS ||--o{ TREATMENTS : "appointment_id (nullable)"
    USERS ||--o{ ADOPTION_LISTINGS : "publisher_id"
    USERS ||--o{ ADOPTION_LISTINGS : "moderated_by (nullable)"
    ANIMALS ||--o{ ADOPTION_LISTINGS : "animal_id (nullable)"
    ADOPTION_LISTINGS ||--o{ ADOPTION_REQUESTS : "listing_id"
    USERS ||--o{ ADOPTION_REQUESTS : "requester_id"
    USERS ||--o{ LOST_FOUND_REPORTS : "reporter_id"
    USERS ||--o{ LOST_FOUND_REPORTS : "moderated_by (nullable)"
```

---

## 3. Ordre exact de création des tables, colonnes et contraintes

L'ordre ci-dessous respecte strictement les dépendances de clés étrangères (**aucune référence circulaire**) :

### 1. `users`
| Colonne | Type SQL | Contraintes |
| :--- | :--- | :--- |
| `id` | `BIGINT` | `PRIMARY KEY AUTO_INCREMENT` |
| `first_name` | `VARCHAR(80)` | `NOT NULL` |
| `last_name` | `VARCHAR(80)` | `NOT NULL` |
| `email` | `VARCHAR(150)` | `NOT NULL UNIQUE` |
| `password_hash` | `VARCHAR(100)` | `NOT NULL` (hash BCrypt) |
| `phone` | `VARCHAR(30)` | `NULL` |
| `role` | `VARCHAR(20)` | `NOT NULL CHECK (role IN ('OWNER','VETERINARIAN','ADMIN'))` |
| `active` | `BOOLEAN` | `NOT NULL DEFAULT TRUE` |
| `created_at` | `DATETIME` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` |

### 2. `veterinarian_profiles` *(dépend de `users`)*
| Colonne | Type SQL | Contraintes |
| :--- | :--- | :--- |
| `user_id` | `BIGINT` | `PRIMARY KEY`, `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |
| `license_number` | `VARCHAR(60)` | `NOT NULL UNIQUE` |
| `specialty` | `VARCHAR(120)` | `NOT NULL` |
| `clinic_address` | `VARCHAR(255)` | `NULL` |
| `available` | `BOOLEAN` | `NOT NULL DEFAULT TRUE` |

### 3. `animals` *(dépend de `users`)*
| Colonne | Type SQL | Contraintes |
| :--- | :--- | :--- |
| `id` | `BIGINT` | `PRIMARY KEY AUTO_INCREMENT` |
| `owner_id` | `BIGINT` | `NOT NULL`, `FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE RESTRICT` |
| `name` | `VARCHAR(80)` | `NOT NULL` |
| `species_code` | `VARCHAR(30)` | `NOT NULL` *(validé via XML/XPath)* |
| `breed_code` | `VARCHAR(30)` | `NOT NULL` *(validé via XML/XPath)* |
| `birth_date` | `DATE` | `NULL` |
| `sex` | `VARCHAR(10)` | `NOT NULL CHECK (sex IN ('MALE','FEMALE','UNKNOWN'))` |
| `weight_kg` | `DECIMAL(6,2)` | `NULL CHECK (weight_kg IS NULL OR weight_kg > 0)` |
| `active` | `BOOLEAN` | `NOT NULL DEFAULT TRUE` |
| `created_at` | `DATETIME` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` |

*Index :* `idx_animals_owner (owner_id)`.

### 4. `medical_records` *(dépend de `animals`)*
| Colonne | Type SQL | Contraintes |
| :--- | :--- | :--- |
| `id` | `BIGINT` | `PRIMARY KEY AUTO_INCREMENT` |
| `animal_id` | `BIGINT` | `NOT NULL UNIQUE`, `FOREIGN KEY (animal_id) REFERENCES animals(id) ON DELETE CASCADE` |
| `allergies` | `TEXT` | `NULL` |
| `chronic_conditions` | `TEXT` | `NULL` |
| `blood_group` | `VARCHAR(30)` | `NULL` |
| `updated_at` | `DATETIME` | `NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP` |

### 5. `appointments` *(dépend de `animals`, `users`, `veterinarian_profiles`)*
| Colonne | Type SQL | Contraintes |
| :--- | :--- | :--- |
| `id` | `BIGINT` | `PRIMARY KEY AUTO_INCREMENT` |
| `animal_id` | `BIGINT` | `NOT NULL`, `FOREIGN KEY (animal_id) REFERENCES animals(id) ON DELETE RESTRICT` |
| `owner_id` | `BIGINT` | `NOT NULL`, `FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE RESTRICT` |
| `veterinarian_id` | `BIGINT` | `NOT NULL`, `FOREIGN KEY (veterinarian_id) REFERENCES veterinarian_profiles(user_id) ON DELETE RESTRICT` |
| `scheduled_at` | `DATETIME` | `NOT NULL` |
| `reason` | `VARCHAR(255)` | `NOT NULL` |
| `status` | `VARCHAR(20)` | `NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','ACCEPTED','REJECTED','CANCELLED','COMPLETED'))` |
| `rejection_reason` | `VARCHAR(255)` | `NULL` |
| `created_at` | `DATETIME` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` |
| `updated_at` | `DATETIME` | `NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP` |

*Index :* `idx_appt_vet_schedule (veterinarian_id, scheduled_at, status)`, `idx_appt_owner (owner_id)`.

### 6. `vaccinations` *(dépend de `medical_records`, `veterinarian_profiles`)*
| Colonne | Type SQL | Contraintes |
| :--- | :--- | :--- |
| `id` | `BIGINT` | `PRIMARY KEY AUTO_INCREMENT` |
| `medical_record_id` | `BIGINT` | `NOT NULL`, `FOREIGN KEY (medical_record_id) REFERENCES medical_records(id) ON DELETE CASCADE` |
| `veterinarian_id` | `BIGINT` | `NOT NULL`, `FOREIGN KEY (veterinarian_id) REFERENCES veterinarian_profiles(user_id) ON DELETE RESTRICT` |
| `vaccine_code` | `VARCHAR(30)` | `NOT NULL` *(validé via XML/XPath)* |
| `vaccine_name` | `VARCHAR(120)` | `NOT NULL` |
| `administered_date` | `DATE` | `NOT NULL` |
| `next_due_date` | `DATE` | `NULL CHECK (next_due_date IS NULL OR next_due_date > administered_date)` |
| `batch_number` | `VARCHAR(60)` | `NULL` |

### 7. `treatments` *(dépend de `medical_records`, `veterinarian_profiles`, `appointments`)*
| Colonne | Type SQL | Contraintes |
| :--- | :--- | :--- |
| `id` | `BIGINT` | `PRIMARY KEY AUTO_INCREMENT` |
| `medical_record_id` | `BIGINT` | `NOT NULL`, `FOREIGN KEY (medical_record_id) REFERENCES medical_records(id) ON DELETE CASCADE` |
| `veterinarian_id` | `BIGINT` | `NOT NULL`, `FOREIGN KEY (veterinarian_id) REFERENCES veterinarian_profiles(user_id) ON DELETE RESTRICT` |
| `appointment_id` | `BIGINT` | `NULL`, `FOREIGN KEY (appointment_id) REFERENCES appointments(id) ON DELETE SET NULL` |
| `treatment_date` | `DATETIME` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` |
| `diagnosis` | `TEXT` | `NOT NULL` |
| `medication` | `VARCHAR(255)` | `NOT NULL` |
| `dosage` | `VARCHAR(120)` | `NULL` |
| `clinical_notes` | `TEXT` | `NULL` |

### 8. `adoption_listings` *(dépend de `users`, `animals`)*
| Colonne | Type SQL | Contraintes |
| :--- | :--- | :--- |
| `id` | `BIGINT` | `PRIMARY KEY AUTO_INCREMENT` |
| `publisher_id` | `BIGINT` | `NOT NULL`, `FOREIGN KEY (publisher_id) REFERENCES users(id) ON DELETE RESTRICT` |
| `animal_id` | `BIGINT` | `NULL`, `FOREIGN KEY (animal_id) REFERENCES animals(id) ON DELETE SET NULL` |
| `title` | `VARCHAR(140)` | `NOT NULL` |
| `animal_name` | `VARCHAR(80)` | `NOT NULL` |
| `species_code` | `VARCHAR(30)` | `NOT NULL` |
| `breed_code` | `VARCHAR(30)` | `NOT NULL` |
| `age_months` | `INT` | `NULL CHECK (age_months IS NULL OR age_months >= 0)` |
| `sex` | `VARCHAR(10)` | `NOT NULL CHECK (sex IN ('MALE','FEMALE','UNKNOWN'))` |
| `description` | `TEXT` | `NOT NULL` |
| `city` | `VARCHAR(100)` | `NOT NULL` |
| `photo_path` | `VARCHAR(255)` | `NULL` |
| `adoption_status` | `VARCHAR(20)` | `NOT NULL DEFAULT 'AVAILABLE' CHECK (adoption_status IN ('AVAILABLE','ADOPTED','CANCELLED'))` |
| `moderation_status` | `VARCHAR(20)` | `NOT NULL DEFAULT 'PENDING_REVIEW' CHECK (moderation_status IN ('PENDING_REVIEW','APPROVED','REJECTED'))` |
| `moderation_reason` | `VARCHAR(255)` | `NULL` |
| `moderated_by` | `BIGINT` | `NULL`, `FOREIGN KEY (moderated_by) REFERENCES users(id) ON DELETE SET NULL` |
| `moderated_at` | `DATETIME` | `NULL` |
| `created_at` | `DATETIME` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` |
| `updated_at` | `DATETIME` | `NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP` |

*Index :* `idx_adopt_public (moderation_status, adoption_status, species_code, city)`.

### 9. `adoption_requests` *(dépend de `adoption_listings`, `users`)*
| Colonne | Type SQL | Contraintes |
| :--- | :--- | :--- |
| `id` | `BIGINT` | `PRIMARY KEY AUTO_INCREMENT` |
| `listing_id` | `BIGINT` | `NOT NULL`, `FOREIGN KEY (listing_id) REFERENCES adoption_listings(id) ON DELETE CASCADE` |
| `requester_id` | `BIGINT` | `NOT NULL`, `FOREIGN KEY (requester_id) REFERENCES users(id) ON DELETE CASCADE` |
| `motivation_message` | `TEXT` | `NOT NULL` |
| `status` | `VARCHAR(20)` | `NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','ACCEPTED','REJECTED','CANCELLED'))` |
| `response_note` | `VARCHAR(255)` | `NULL` |
| `created_at` | `DATETIME` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` |
| `updated_at` | `DATETIME` | `NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP` |

*Règle d'unicité :* contrôle métier + index `idx_adopt_req_unique_check (listing_id, requester_id, status)` empêchant plus d'une demande `PENDING` par couple `(listing_id, requester_id)`.

### 10. `lost_found_reports` *(dépend de `users`)*
| Colonne | Type SQL | Contraintes |
| :--- | :--- | :--- |
| `id` | `BIGINT` | `PRIMARY KEY AUTO_INCREMENT` |
| `reporter_id` | `BIGINT` | `NOT NULL`, `FOREIGN KEY (reporter_id) REFERENCES users(id) ON DELETE RESTRICT` |
| `report_type` | `VARCHAR(10)` | `NOT NULL CHECK (report_type IN ('LOST','FOUND'))` |
| `animal_name` | `VARCHAR(80)` | `NULL` *(facultatif pour un animal trouvé inconnu)* |
| `species_code` | `VARCHAR(30)` | `NOT NULL` |
| `breed_code` | `VARCHAR(30)` | `NOT NULL` |
| `description` | `TEXT` | `NOT NULL` |
| `photo_path` | `VARCHAR(255)` | `NULL` |
| `event_date` | `DATE` | `NOT NULL` |
| `location` | `VARCHAR(180)` | `NOT NULL` |
| `contact_phone` | `VARCHAR(30)` | `NOT NULL` |
| `status` | `VARCHAR(20)` | `NOT NULL CHECK (status IN ('LOST','FOUND','RECOVERED','CLOSED'))` |
| `moderation_status` | `VARCHAR(20)` | `NOT NULL DEFAULT 'PENDING_REVIEW' CHECK (moderation_status IN ('PENDING_REVIEW','APPROVED','REJECTED'))` |
| `moderation_reason` | `VARCHAR(255)` | `NULL` |
| `moderated_by` | `BIGINT` | `NULL`, `FOREIGN KEY (moderated_by) REFERENCES users(id) ON DELETE SET NULL` |
| `moderated_at` | `DATETIME` | `NULL` |
| `created_at` | `DATETIME` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` |
| `updated_at` | `DATETIME` | `NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP` |

*Index :* `idx_lf_public (moderation_status, report_type, status, species_code, location)`.

---

## 4. Cohérence transactionnelle du transfert de propriété (Adoption)

Lors de l'acceptation d'une demande `adoption_requests.id = reqId`, le DAO JDBC exécute dans une **transaction unique** (`SELECT ... FOR UPDATE` sur la ligne `adoption_listings` concernée pour éviter toute double acceptation concurrente) :
1. Vérification `adoption_status = 'AVAILABLE'` et `moderation_status = 'APPROVED'`.
2. `UPDATE adoption_requests SET status = 'ACCEPTED' WHERE id = ?`
3. `UPDATE adoption_requests SET status = 'REJECTED', response_note = 'Animal déjà adopté' WHERE listing_id = ? AND id <> ? AND status = 'PENDING'`
4. `UPDATE adoption_listings SET adoption_status = 'ADOPTED' WHERE id = ?`
5. Transfert ou création de l'animal :
   - Si `animal_id IS NOT NULL` : `UPDATE animals SET owner_id = ? WHERE id = ?` et `UPDATE appointments SET status = 'CANCELLED' WHERE animal_id = ? AND owner_id = ? AND status = 'PENDING'`.
   - Si `animal_id IS NULL` : `INSERT INTO animals (...)` pour `requester_id`, `INSERT INTO medical_records (animal_id) VALUES (?)`, puis `UPDATE adoption_listings SET animal_id = ? WHERE id = ?`.
6. `connection.commit()`. En cas d'erreur, `connection.rollback()`.
