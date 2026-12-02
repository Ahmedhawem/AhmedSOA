-- PawCare - Jeu de données initiales de démonstration locale
-- Mots de passe stockés exclusivement sous forme de hash BCrypt ($2a$10$...).
-- Voir sql/README.md pour les identifiants de test en environnement local.

USE pawcare;

-- Compte Administrateur
INSERT INTO users (first_name, last_name, email, password_hash, phone, role, active)
SELECT 'Admin', 'PawCare', 'admin@pawcare.local',
       '$2a$10$xSlKmpZAl7mQtMBCw2SFuucVk2IXO70/gH9X1ztNRkzCPY6CnaUwe',
       '+33600000001', 'ADMIN', TRUE
WHERE NOT EXISTS (
    SELECT 1 FROM users WHERE email = 'admin@pawcare.local'
);

-- Compte Vétérinaire + profil clinique associé
INSERT INTO users (first_name, last_name, email, password_hash, phone, role, active)
SELECT 'Claire', 'Martin', 'vet@pawcare.local',
       '$2a$10$0R/YYLalp80LkbK/c.WVmeUpyoHwZ9NofaxQCtCw34frFLXUhbyYu',
       '+33600000002', 'VETERINARIAN', TRUE
WHERE NOT EXISTS (
    SELECT 1 FROM users WHERE email = 'vet@pawcare.local'
);

INSERT INTO veterinarian_profiles (user_id, license_number, specialty, clinic_address, available)
SELECT u.id, 'VET-PAWCARE-001', 'Médecine générale vétérinaire', '12 Rue des Lilas, Lyon', TRUE
FROM users u
WHERE u.email = 'vet@pawcare.local'
  AND NOT EXISTS (
      SELECT 1 FROM veterinarian_profiles vp WHERE vp.user_id = u.id
  );

-- Compte Propriétaire
INSERT INTO users (first_name, last_name, email, password_hash, phone, role, active)
SELECT 'Lucas', 'Bernard', 'owner@pawcare.local',
       '$2a$10$5cnkeSBmmZV/FMSITpm93urgTfYkVY1mp9FrUf8Wh3TsI73TVXOhS',
       '+33600000003', 'OWNER', TRUE
WHERE NOT EXISTS (
    SELECT 1 FROM users WHERE email = 'owner@pawcare.local'
);
