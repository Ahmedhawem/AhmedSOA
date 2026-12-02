-- PawCare - Schéma relationnel MySQL 8 (InnoDB / utf8mb4)
-- Ordre de création strictement conforme à docs/phase1/database-design.md

CREATE DATABASE IF NOT EXISTS pawcare
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

USE pawcare;

-- 1. users
CREATE TABLE IF NOT EXISTS users (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    first_name VARCHAR(80) NOT NULL,
    last_name VARCHAR(80) NOT NULL,
    email VARCHAR(150) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    phone VARCHAR(30) NULL,
    role VARCHAR(20) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_users_role CHECK (role IN ('OWNER', 'VETERINARIAN', 'ADMIN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 2. veterinarian_profiles (dépend de users)
CREATE TABLE IF NOT EXISTS veterinarian_profiles (
    user_id BIGINT PRIMARY KEY,
    license_number VARCHAR(60) NOT NULL UNIQUE,
    specialty VARCHAR(120) NOT NULL,
    clinic_address VARCHAR(255) NULL,
    available BOOLEAN NOT NULL DEFAULT TRUE,
    CONSTRAINT fk_vet_profiles_user
        FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 3. animals (dépend de users)
CREATE TABLE IF NOT EXISTS animals (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    owner_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    species_code VARCHAR(30) NOT NULL,
    breed_code VARCHAR(30) NOT NULL,
    birth_date DATE NULL,
    sex VARCHAR(10) NOT NULL,
    weight_kg DECIMAL(6,2) NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_animals_sex CHECK (sex IN ('MALE', 'FEMALE', 'UNKNOWN')),
    CONSTRAINT chk_animals_weight CHECK (weight_kg IS NULL OR weight_kg > 0),
    CONSTRAINT fk_animals_owner
        FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE RESTRICT,
    INDEX idx_animals_owner (owner_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 4. medical_records (dépend de animals)
CREATE TABLE IF NOT EXISTS medical_records (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    animal_id BIGINT NOT NULL UNIQUE,
    allergies TEXT NULL,
    chronic_conditions TEXT NULL,
    blood_group VARCHAR(30) NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_medical_records_animal
        FOREIGN KEY (animal_id) REFERENCES animals(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 5. appointments (dépend de animals, users, veterinarian_profiles)
CREATE TABLE IF NOT EXISTS appointments (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    animal_id BIGINT NOT NULL,
    owner_id BIGINT NOT NULL,
    veterinarian_id BIGINT NOT NULL,
    scheduled_at DATETIME NOT NULL,
    reason VARCHAR(255) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    rejection_reason VARCHAR(255) NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT chk_appointments_status
        CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'CANCELLED', 'COMPLETED')),
    CONSTRAINT fk_appointments_animal
        FOREIGN KEY (animal_id) REFERENCES animals(id) ON DELETE RESTRICT,
    CONSTRAINT fk_appointments_owner
        FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_appointments_vet
        FOREIGN KEY (veterinarian_id) REFERENCES veterinarian_profiles(user_id) ON DELETE RESTRICT,
    INDEX idx_appt_vet_schedule (veterinarian_id, scheduled_at, status),
    INDEX idx_appt_owner (owner_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 6. vaccinations (dépend de medical_records, veterinarian_profiles)
CREATE TABLE IF NOT EXISTS vaccinations (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    medical_record_id BIGINT NOT NULL,
    veterinarian_id BIGINT NOT NULL,
    vaccine_code VARCHAR(30) NOT NULL,
    vaccine_name VARCHAR(120) NOT NULL,
    administered_date DATE NOT NULL,
    next_due_date DATE NULL,
    batch_number VARCHAR(60) NULL,
    CONSTRAINT chk_vaccinations_next_due
        CHECK (next_due_date IS NULL OR next_due_date > administered_date),
    CONSTRAINT fk_vaccinations_record
        FOREIGN KEY (medical_record_id) REFERENCES medical_records(id) ON DELETE CASCADE,
    CONSTRAINT fk_vaccinations_vet
        FOREIGN KEY (veterinarian_id) REFERENCES veterinarian_profiles(user_id) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 7. treatments (dépend de medical_records, veterinarian_profiles, appointments)
CREATE TABLE IF NOT EXISTS treatments (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    medical_record_id BIGINT NOT NULL,
    veterinarian_id BIGINT NOT NULL,
    appointment_id BIGINT NULL,
    treatment_date DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    diagnosis TEXT NOT NULL,
    medication VARCHAR(255) NOT NULL,
    dosage VARCHAR(120) NULL,
    clinical_notes TEXT NULL,
    CONSTRAINT fk_treatments_record
        FOREIGN KEY (medical_record_id) REFERENCES medical_records(id) ON DELETE CASCADE,
    CONSTRAINT fk_treatments_vet
        FOREIGN KEY (veterinarian_id) REFERENCES veterinarian_profiles(user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_treatments_appointment
        FOREIGN KEY (appointment_id) REFERENCES appointments(id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 8. adoption_listings (dépend de users, animals)
CREATE TABLE IF NOT EXISTS adoption_listings (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    publisher_id BIGINT NOT NULL,
    animal_id BIGINT NULL,
    title VARCHAR(140) NOT NULL,
    animal_name VARCHAR(80) NOT NULL,
    species_code VARCHAR(30) NOT NULL,
    breed_code VARCHAR(30) NOT NULL,
    age_months INT NULL,
    sex VARCHAR(10) NOT NULL,
    description TEXT NOT NULL,
    city VARCHAR(100) NOT NULL,
    photo_path VARCHAR(255) NULL,
    adoption_status VARCHAR(20) NOT NULL DEFAULT 'AVAILABLE',
    moderation_status VARCHAR(20) NOT NULL DEFAULT 'PENDING_REVIEW',
    moderation_reason VARCHAR(255) NULL,
    moderated_by BIGINT NULL,
    moderated_at DATETIME NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT chk_adopt_age_months CHECK (age_months IS NULL OR age_months >= 0),
    CONSTRAINT chk_adopt_sex CHECK (sex IN ('MALE', 'FEMALE', 'UNKNOWN')),
    CONSTRAINT chk_adopt_status CHECK (adoption_status IN ('AVAILABLE', 'ADOPTED', 'CANCELLED')),
    CONSTRAINT chk_adopt_moderation_status
        CHECK (moderation_status IN ('PENDING_REVIEW', 'APPROVED', 'REJECTED')),
    CONSTRAINT fk_adopt_publisher
        FOREIGN KEY (publisher_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_adopt_animal
        FOREIGN KEY (animal_id) REFERENCES animals(id) ON DELETE SET NULL,
    CONSTRAINT fk_adopt_moderator
        FOREIGN KEY (moderated_by) REFERENCES users(id) ON DELETE SET NULL,
    INDEX idx_adopt_public (moderation_status, adoption_status, species_code, city)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 9. adoption_requests (dépend de adoption_listings, users)
CREATE TABLE IF NOT EXISTS adoption_requests (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    listing_id BIGINT NOT NULL,
    requester_id BIGINT NOT NULL,
    motivation_message TEXT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    response_note VARCHAR(255) NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT chk_adopt_req_status
        CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'CANCELLED')),
    CONSTRAINT fk_adopt_req_listing
        FOREIGN KEY (listing_id) REFERENCES adoption_listings(id) ON DELETE CASCADE,
    CONSTRAINT fk_adopt_req_requester
        FOREIGN KEY (requester_id) REFERENCES users(id) ON DELETE CASCADE,
    INDEX idx_adopt_req_unique_check (listing_id, requester_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 10. lost_found_reports (dépend de users)
CREATE TABLE IF NOT EXISTS lost_found_reports (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    reporter_id BIGINT NOT NULL,
    report_type VARCHAR(10) NOT NULL,
    animal_name VARCHAR(80) NULL,
    species_code VARCHAR(30) NOT NULL,
    breed_code VARCHAR(30) NOT NULL,
    description TEXT NOT NULL,
    photo_path VARCHAR(255) NULL,
    event_date DATE NOT NULL,
    location VARCHAR(180) NOT NULL,
    contact_phone VARCHAR(30) NOT NULL,
    status VARCHAR(20) NOT NULL,
    moderation_status VARCHAR(20) NOT NULL DEFAULT 'PENDING_REVIEW',
    moderation_reason VARCHAR(255) NULL,
    moderated_by BIGINT NULL,
    moderated_at DATETIME NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT chk_lf_report_type CHECK (report_type IN ('LOST', 'FOUND')),
    CONSTRAINT chk_lf_status CHECK (status IN ('LOST', 'FOUND', 'RECOVERED', 'CLOSED')),
    CONSTRAINT chk_lf_moderation_status
        CHECK (moderation_status IN ('PENDING_REVIEW', 'APPROVED', 'REJECTED')),
    CONSTRAINT fk_lf_reporter
        FOREIGN KEY (reporter_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_lf_moderator
        FOREIGN KEY (moderated_by) REFERENCES users(id) ON DELETE SET NULL,
    INDEX idx_lf_public (moderation_status, report_type, status, species_code, location)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
