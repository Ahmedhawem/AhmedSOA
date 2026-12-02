# PawCare — Répartition du travail et planning

## 1. Répartition équilibrée entre les deux étudiants

Chaque étudiant intervient sur **la couche données (JDBC), la logique métier, les API et l'interface Web**, afin que les deux membres du binôme puissent défendre l'ensemble de l'architecture lors de la soutenance.

### Socle commun (réalisé ensemble en début de Phase 2)
- Initialisation du projet Maven (`pom.xml`), configuration `web.xml` (Servlet 6.0) et `sun-jaxws.xml`, vérification `mvn dependency:tree` sur Tomcat 10.1.
- Script SQL complet (`schema.sql` + jeu de données initiales avec un compte `ADMIN` et un compte `VETERINARIAN` de démonstration).
- Fichiers `pawcare-catalog.xml` et `pawcare-catalog.xsd`.
- Utilitaires transverses : connexion JDBC (`DatabaseConfig`), hachage BCrypt, génération/validation de jeton d'authentification, filtre RBAC, `ExceptionMapper` REST, gabarit CSS commun.

### Étudiant 1 — Pôle Soins vétérinaires, SOAP & Référentiel XML (Module A + Socle Auth/XML)
- **Couche XML** : `CatalogXmlService` / `CatalogXmlDao` (validation XSD + requêtes XPath) et resource REST `/api/catalog/*`.
- **Backend REST** :
  - `AuthResource` / `AuthService` (`/api/auth/register`, `/login`, `/me`).
  - `AnimalResource` / `AnimalService` (`/api/animals/*` avec création atomique du dossier médical).
  - `MedicalResource` / `MedicalService` (dossiers médicaux, vaccinations, traitements, passage auto du RDV à `COMPLETED`).
- **Backend SOAP (Metro)** :
  - `AppointmentWebService` (`/ws/appointments?wsdl`) : `requestAppointment`, `acceptAppointment`, `rejectAppointment`, `cancelAppointment`, `getOwnerAppointments`, `getVetAppointments` + `SOAPFault` métier.
- **Frontend HTML/CSS/JS** :
  - Pages `login.html`, `register.html`.
  - Espace Propriétaire : gestion des animaux, consultation du dossier médical/vaccins, prise et suivi des RDV (appels SOAP depuis JS).
  - Espace Vétérinaire : gestion des demandes de RDV (SOAP) et saisie des diagnostics/traitements/vaccinations (REST).
- **Tests** : Collection Postman (Auth, Catalogue, Animaux, Médical) + Projet SoapUI (`AppointmentWebService`).

### Étudiant 2 — Pôle Adoption, Signalements & Administration (Modules B, C, D)
- **Socle Médias** : gestion sécurisée de l'upload photo (`multipart/form-data` Jersey) et endpoint de lecture des images.
- **Backend REST** :
  - `AdoptionResource` / `AdoptionService` (annonces, recherche publique sur `APPROVED`, demandes d'adoption, transaction JDBC de transfert de propriété).
  - `LostFoundResource` / `LostFoundService` (déclaration `LOST`/`FOUND`, recherche publique sur `APPROVED`, transitions de statut `RECOVERED`/`CLOSED`).
  - `AdminResource` / `AdminService` (gestion utilisateurs, création/édition vétérinaires, file de modération *a priori* `APPROVE`/`REJECT` avec motif obligatoire, statistiques `/api/admin/stats`).
- **Frontend HTML/CSS/JS** :
  - Pages publiques & authentifiées : `adoptions.html` (catalogue filtrable, publication, suivi des demandes reçues/envoyées) et `lost-found.html` (galerie filtrable, formulaire déclaration avec photo, mise à jour de statut).
  - Espace Administrateur (`admin.html`) : gestion utilisateurs/vétérinaires, file de modération *a priori*, tableau de bord statistiques.
- **Tests** : Collection Postman (Adoption + transfert propriété, Perdus/Retrouvés, Modération, Admin/Stats).

---

## 2. Planning des prochaines phases

| Phase | Objectifs principaux | Critère de validation ("Done") |
| :--- | :--- | :--- |
| **Phase 2 — Socle technique & BDD** | Setup Maven (`pom.xml`), Tomcat 10.1, `schema.sql` MySQL 8, `pawcare-catalog.xml`/`.xsd`, couche `CatalogXmlService`, utilitaires JDBC + BCrypt + Auth. | Application déployée sur Tomcat 10.1 sans erreur `jakarta.*`, base créée, XML validé par XSD, `/api/health` ou `/api/catalog/species` et `?wsdl` de test opérationnels. |
| **Phase 3 — Services Backend (REST & SOAP)** | Développement complet des DAO JDBC, Services métier, endpoints REST (Modules A, B, C, D) et `AppointmentWebService` SOAP. | Tous les cas nominaux et d'erreur (RBAC, anti-chevauchement RDV, modération *a priori*, transfert adoption) validés via **Postman** et **SoapUI**. |
| **Phase 4 — Interface Web & Intégration** | Développement des pages HTML5/CSS3/JS Vanilla, branchement sur les API REST et le endpoint SOAP, gestion d'upload photo et affichage des erreurs métier. | Parcours complets des 4 acteurs fonctionnels depuis le navigateur sans passer par Postman/SoapUI. |
| **Phase 5 — Recette finale & Soutenance** | Tests bout-en-bout croisés, vérification des cas limites, rédaction du rapport final et préparation de la démo. | Jeu de tests complet réussi, documentation à jour, démonstration prête. |

---

## 3. Points de vigilance techniques restants pour le démarrage de la Phase 2

1. **Coexistence Jersey 3.1.x + Metro `jaxws-rt` 4.0.x dans le même WAR** : vérifier via `mvn dependency:tree` lors du premier build que `jakarta.xml.bind-api` (`4.0.x`) et `jakarta.activation-api` (`2.1.x`) ne génèrent aucun conflit de version entre Jersey et Metro sur Tomcat 10.1.
2. **Enveloppes SOAP depuis JavaScript Vanilla** : le frontend n'utilisant pas de librairie lourde, un petit helper JS dédié (`soapClient.js`) devra construire les enveloppes XML propres, envoyer les requêtes `POST` avec `Content-Type: text/xml; charset=utf-8` et parser la réponse/les `SOAPFault` via `DOMParser`. Le jeton d'authentification sera transmis via en-tête HTTP `Authorization: Bearer ...` (lu par le filtre Servlet ou `WebServiceContext` côté serveur).
3. **Stockage des photos uploadées** : stocker les images dans un répertoire externe configurable (ex. variable d'environnement / propriété système ou dossier dédié hors du `.war` explosé) afin d'éviter la perte des photos lors d'un redéploiement Tomcat.
