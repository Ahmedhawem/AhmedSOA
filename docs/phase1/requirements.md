# PawCare — Objectifs, acteurs, permissions et règles métier

## 1. Objectifs fonctionnels et non fonctionnels

### 1.1 Objectifs fonctionnels par module

| Module | Identifiant | Objectif fonctionnel |
| :--- | :--- | :--- |
| **Module A — Soins vétérinaires** | **EF-A1** | Permettre l'inscription d'un propriétaire, la connexion de tout utilisateur actif et l'accès aux profils vétérinaires. |
| | **EF-A2** | Permettre au propriétaire d'ajouter, consulter, modifier et supprimer/archiver uniquement ses propres animaux. |
| | **EF-A3** | Maintenir un dossier médical par animal (allergies, maladies chroniques, groupe sanguin) consultable par le propriétaire et modifiable par le vétérinaire. |
| | **EF-A4** | Permettre au vétérinaire d'enregistrer des vaccinations et des traitements (avec diagnostic, médicament, posologie et notes) et de consulter les recommandations vaccinales XML. |
| | **EF-A5** | Gérer le workflow des rendez-vous vétérinaires via SOAP : demande, consultation, acceptation, refus motivé et annulation sous conditions métier. |
| **Module B — Adoption** | **EF-B1** | Permettre à un utilisateur authentifié de publier un animal à adopter (avec photo, description, localisation, lien optionnel vers un animal enregistré). |
| | **EF-B2** | Permettre aux visiteurs et utilisateurs de consulter et rechercher les annonces **approuvées et disponibles**. |
| | **EF-B3** | Permettre à un utilisateur authentifié d'envoyer une demande d'adoption motivée sur une annonce approuvée et disponible. |
| | **EF-B4** | Permettre à l'annonceur d'accepter ou de refuser une demande reçue et de mettre à jour le statut de l'annonce (`AVAILABLE`, `ADOPTED`, `CANCELLED`). |
| | **EF-B5** | Assurer automatiquement le transfert de propriété (ou la création de la fiche animal pour l'adoptant) lors de l'acceptation d'une demande. |
| **Module C — Perdus & retrouvés** | **EF-C1** | Permettre à un utilisateur authentifié de déclarer un animal perdu (`LOST`) ou trouvé (`FOUND`) avec photo, description, date, localisation et contact. |
| | **EF-C2** | Permettre aux visiteurs et utilisateurs de consulter et rechercher les signalements **approuvés** selon type, espèce, localisation et statut. |
| | **EF-C3** | Permettre au déclarant de mettre à jour le statut de son signalement : `LOST`/`FOUND` → `RECOVERED` (retrouvé) → `CLOSED` (clôturé). |
| **Module D — Administration** | **EF-D1** | Permettre à l'administrateur de consulter, activer, désactiver ou supprimer logiquement les comptes utilisateurs. |
| | **EF-D2** | Permettre à l'administrateur de créer, modifier et activer/désactiver les profils vétérinaires. |
| | **EF-D3** | Appliquer une **modération a priori** : approuver (`APPROVE`) ou rejeter (`REJECT` avec motif obligatoire) les annonces d'adoption et signalements en statut `PENDING_REVIEW`. |
| | **EF-D4** | Fournir à l'administrateur un tableau de bord des statistiques principales de la plateforme. |

### 1.2 Objectifs non fonctionnels
- **ENF-01 — Architecture en couches** : Séparation stricte Présentation / Exposition (REST & SOAP) / Métier / DAO (JDBC & XML). Aucune requête SQL ni règle métier dans les contrôleurs ou le JS.
- **ENF-02 — Standards SOA** :
  - REST (Jersey 3.x) : verbes HTTP adaptés, JSON, codes `200`, `201`, `204`, `400`, `401`, `403`, `404`, `409`, `500` avec DTO d'erreur homogène.
  - SOAP (Jakarta XML WS / Metro) : contrat WSDL valide, sérialisation JAXB et `SOAPFault` métier explicites.
- **ENF-03 — Validation XML / XSD / XPath** : Validation systématique du catalogue XML contre son schéma XSD avant exploitation et interrogation ciblée via XPath.
- **ENF-04 — Sécurité serveur** :
  - Hachage des mots de passe avec **BCrypt** (jamais en clair).
  - Authentification par jeton sécurisé transmis côté client (header `Authorization: Bearer ...`) et validé côté serveur à chaque requête protégée.
  - Contrôle RBAC et vérification stricte de propriété des ressources côté serveur (ex. un `OWNER` ne peut modifier que ses animaux, annonces ou signalements).
  - Protection anti-injection SQL via `PreparedStatement` exclusivement.
  - Validation des fichiers uploadés (extensions/MIME `image/jpeg`, `image/png`, taille max 5 Mo, renommage sécurisé côté serveur).
- **ENF-05 — Intégrité transactionnelle** : Utilisation explicite de transactions JDBC (`autoCommit = false`) pour les opérations composites (création animal + dossier médical, création vétérinaire, acceptation d'adoption + transfert de propriété).
- **ENF-06 — Testabilité** : Tests manuels et automatisables des contrats REST (Postman / cURL) et du contrat WSDL SOAP (SoapUI).

---

## 2. Acteurs et permissions

### 2.1 Identification des acteurs

1. **Visiteur (`VISITOR` — non authentifié)** :
   - Peut consulter et rechercher les annonces d'adoption ayant `moderation_status = APPROVED` et `adoption_status = AVAILABLE`.
   - Peut consulter et rechercher les signalements perdus/retrouvés ayant `moderation_status = APPROVED`.
   - Peut consulter la liste des vétérinaires disponibles et le référentiel espèces/races.
   - Peut s'inscrire (`OWNER`) et s'authentifier.
   - *Restriction* : ne peut ni publier, ni demander une adoption, ni déclarer un animal, ni accéder aux soins vétérinaires.

2. **Propriétaire (`OWNER` — utilisateur authentifié)** :
   - Hérite des droits de consultation du Visiteur.
   - Gère son profil et ses propres animaux (CRUD).
   - Consulte les dossiers médicaux, vaccinations et traitements de ses propres animaux.
   - Demande, consulte et annule (sous conditions) ses rendez-vous vétérinaires via SOAP.
   - Publie des annonces d'adoption, consulte ses annonces (y compris `PENDING_REVIEW` et `REJECTED`), accepte/refuse les demandes reçues, met à jour le statut d'adoption.
   - Envoie et annule ses demandes d'adoption sur les annonces d'autres utilisateurs.
   - Déclare des signalements perdus/trouvés et met à jour le statut de ses propres signalements.

3. **Vétérinaire (`VETERINARIAN` — utilisateur authentifié)** :
   - Compte créé et géré par l'Administrateur (`users` + `veterinarian_profiles`).
   - Consulte ses rendez-vous, accepte, refuse (avec motif) ou annule un rendez-vous via SOAP.
   - Consulte les fiches et dossiers médicaux des animaux qui lui sont confiés (via un rendez-vous ou prise en charge clinique).
   - Met à jour le dossier médical et enregistre des vaccinations et des traitements.
   - Peut consulter les annonces et signalements approuvés comme tout utilisateur connecté.

4. **Administrateur (`ADMIN` — utilisateur authentifié)** :
   - Gère tous les comptes utilisateurs (consultation, activation/désactivation, suppression logique).
   - Crée, modifie et active/désactive les comptes vétérinaires.
   - Modère *a priori* toutes les annonces d'adoption et tous les signalements (`APPROVE` ou `REJECT` avec motif obligatoire).
   - Consulte les statistiques globales de la plateforme.

### 2.2 Matrice synthèse des permissions (RBAC)

| Fonctionnalité / Ressource | Visiteur | Propriétaire (`OWNER`) | Vétérinaire (`VETERINARIAN`) | Administrateur (`ADMIN`) |
| :--- | :---: | :---: | :---: | :---: |
| Inscription (`OWNER`) & Connexion | Oui | Connexion | Connexion | Connexion |
| Consulter annonces `APPROVED` & `AVAILABLE` | Oui | Oui | Oui | Oui (toutes) |
| Consulter signalements `APPROVED` | Oui | Oui | Oui | Oui (tous) |
| Consulter catalogue XML (espèces/races/vaccins) | Lecture | Lecture | Lecture | Lecture / Gestion |
| CRUD de ses propres animaux | Non | Oui (les siens) | Lecture (suivis) | Lecture |
| Consulter dossier médical / vaccins / traitements | Non | Oui (ses animaux) | Oui (animaux suivis) | Non |
| Modifier dossier / ajouter vaccin / traitement | Non | Non | Oui | Non |
| Demander un RDV vétérinaire (SOAP) | Non | Oui (ses animaux) | Non | Non |
| Accepter / Refuser un RDV (SOAP) | Non | Non | Oui (les siens) | Non |
| Annuler un RDV (SOAP) | Non | Oui (les siens, >= 24 h) | Oui (les siens) | Non (ou supervision) |
| Publier / Modifier / Clôturer annonce d'adoption | Non | Oui (les siennes) | Non | Modération |
| Envoyer / Annuler demande d'adoption | Non | Oui (hors propres annonces) | Non | Non |
| Accepter / Refuser une demande d'adoption | Non | Oui (sur ses annonces) | Non | Non |
| Déclarer / Mettre à jour signalement perdu/trouvé | Non | Oui (les siens) | Non | Modération |
| Gérer comptes utilisateurs & vétérinaires | Non | Non | Non | Oui |
| Modérer annonces & signalements (`APPROVE`/`REJECT`) | Non | Non | Non | Oui |
| Consulter statistiques principales | Non | Non | Non | Oui |

---

## 3. Règles métier transversales critiques

### 3.1 Modération *a priori* (Modules B, C et D)
1. Toute nouvelle annonce d'adoption (`adoption_listings`) et tout nouveau signalement (`lost_found_reports`) sont créés avec `moderation_status = 'PENDING_REVIEW'`.
2. Tant que `moderation_status` vaut `PENDING_REVIEW` ou `REJECTED`, l'élément est **invisible au public** et aucune demande d'adoption ne peut être soumise sur l'annonce.
3. L'auteur peut consulter ses propres éléments en attente ou rejetés (et voir le motif de rejet).
4. L'administrateur décide `APPROVE` (`moderation_status = 'APPROVED'`) ou `REJECT` (`moderation_status = 'REJECTED'`, avec `moderation_reason` non vide obligatoire).
5. Si l'auteur modifie le contenu d'une annonce ou d'un signalement déjà publié, son statut de modération repasse à `PENDING_REVIEW` afin d'éviter le contournement de la modération.

### 3.2 Transfert de propriété lors d'une adoption (Module B + Module A)
Lorsqu'un annonceur accepte une demande d'adoption (`request.status -> ACCEPTED`) :
1. L'annonce doit être `APPROVED` et `AVAILABLE` ; la demande doit être `PENDING`.
2. **Cas 1 — Animal déjà enregistré (`listing.animal_id` non nul)** :
   - Dans la même transaction JDBC, `animals.owner_id` est mis à jour vers l'identifiant du demandeur (`requester_id`).
   - Le dossier médical (`medical_records`), les vaccinations et les traitements restent liés à l'animal : l'adoptant hérite de l'historique médical complet.
   - Les éventuels rendez-vous `PENDING` liés à l'ancien propriétaire sont automatiquement annulés (`CANCELLED`). (Règle amont : un animal ayant un rendez-vous `ACCEPTED` futur ne peut pas être publié ou transféré tant que ce rendez-vous n'est pas traité/annulé).
3. **Cas 2 — Animal non enregistré au préalable (`listing.animal_id` nul)** :
   - Dans la même transaction JDBC, une nouvelle fiche `animals` (avec `owner_id = requester_id`) et un `medical_records` initial sont créés à partir des informations de l'annonce (`animal_name`, `species_code`, `breed_code`, `sex`, date de naissance estimée depuis `age_months`).
   - `adoption_listings.animal_id` est renseigné avec ce nouvel ID pour assurer la traçabilité.
4. Simultanément : `adoption_listings.adoption_status` passe à `ADOPTED`, la demande retenue passe à `ACCEPTED` et toutes les autres demandes `PENDING` de l'annonce passent automatiquement à `REJECTED`.

### 3.3 Workflow des rendez-vous vétérinaires (Module A — SOAP)
- Un rendez-vous ne peut pas être demandé dans le passé.
- L'animal doit appartenir au propriétaire demandeur et être actif ; le vétérinaire doit exister, être actif et disponible.
- **Anti-chevauchement** : un vétérinaire ne peut pas avoir deux rendez-vous `ACCEPTED` sur le même créneau horaire (fenêtre de 30 minutes par défaut).
- **Refus** : nécessite un `rejection_reason` obligatoire.
- **Annulation** : possible uniquement si le statut actuel est `PENDING` ou `ACCEPTED`. Pour le propriétaire, l'annulation est bloquée à moins de **24 heures** de `scheduled_at`.
- **Clôture médicale** : lorsqu'un vétérinaire enregistre un traitement lié à un rendez-vous `ACCEPTED`, ce rendez-vous passe à `COMPLETED`.
