# PawCare — Architecture technique, répartition REST/SOAP et XML/XSD/XPath

## 1. Architecture en couches proposée

L'application suit une **architecture en 4 couches** packagée en un fichier `.war` Maven déployé sur **Apache Tomcat 10.1+** :

```mermaid
flowchart TB
    UI["Couche 1 — Présentation Web<br/>(HTML5, CSS3, JavaScript Vanilla)"]

    subgraph API["Couche 2 — Exposition des Services & Sécurité"]
        SEC["Filtre Auth / RBAC & Gestion Erreurs"]
        REST["Services REST (Jersey 3.x / JSON + Multipart)"]
        SOAP["Service SOAP (Metro jaxws-rt 4.0.x / WSDL + JAXB)"]
    end

    BIZ["Couche 3 — Logique Métier (Services Java purs)<br/>AuthService, AnimalService, MedicalService, AppointmentService,<br/>AdoptionService, LostFoundService, AdminService, CatalogXmlService"]

    subgraph DATA["Couche 4 — Accès aux Données & Médias"]
        JDBC["DAO JDBC (PreparedStatement + Transactions)<br/>MySQL 8"]
        XML["DAO XML / JAXP<br/>Validation XSD + Requêtes XPath"]
        MEDIA["Stockage Fichiers Médias<br/>(Photos JPG/PNG)"]
    end

    UI -->|"fetch JSON / Multipart"| REST
    UI -->|"fetch Enveloppe SOAP XML"| SOAP
    REST --> SEC
    SOAP --> SEC
    SEC --> BIZ
    BIZ --> JDBC
    BIZ --> XML
    BIZ --> MEDIA
```

### Rôle détaillé de chaque couche
1. **Couche Présentation (HTML5 / CSS3 / JS Vanilla)** :
   - Vues dédiées par espace : Espace public (accueil, adoption, perdus/retrouvés, connexion/inscription), Espace Propriétaire, Espace Vétérinaire et Espace Administrateur.
   - Aucune logique métier ni secret côté navigateur ; affichage dynamique et messages d'erreurs clairs.
2. **Couche Exposition des Services & Sécurité** :
   - **Jersey 3.x (`@ApplicationPath("/api")`)** : endpoints RESTful JSON, support `multipart/form-data` pour les photos, `ExceptionMapper` centralisé transformant les exceptions métier en réponses JSON structurées (`timestamp`, `status`, `error`, `message`).
   - **Eclipse Metro (`WSServlet` sur `/ws/*`)** : publication du contrat WSDL (`AppointmentWebService`), sérialisation JAXB et conversion des exceptions métier en `SOAPFault` explicites.
   - **Sécurité serveur** : vérification du jeton Bearer, extraction de l'utilisateur courant et contrôle des rôles/propriétés avant appel métier.
3. **Couche Logique Métier** :
   - Classes de service Java indépendantes du protocole HTTP ou SOAP.
   - Centralise toutes les validations (dates, non-chevauchement des RDV, délai d'annulation 24 h, modération *a priori*, transfert de propriété transactionnel lors de l'adoption).
4. **Couche Accès aux Données** :
   - **DAO JDBC (`PreparedStatement`)** : gestion des connexions (DataSource Tomcat ou pool léger), requêtes paramétrées et gestion explicite de `Connection.setAutoCommit(false)` pour les transactions multi-tables.
   - **DAO XML (JAXP)** : validation XSD au chargement/modification et requêtage XPath.

---

## 2. Répartition des fonctionnalités entre SOAP et REST

### Décision architecturale validée
- **Un seul service SOAP principal : `AppointmentWebService`** pour le workflow complet des rendez-vous vétérinaires.
- **Tous les autres modules (Auth, Animaux/Médical, Adoption, Perdus/Retrouvés, Administration, Catalogue XML) en REST** afin de limiter la complexité tout en démontrant clairement la complémentarité des deux styles SOA.

### Tableau de répartition et justification

| Service / Ressource | Protocole | Opérations / Endpoints | Justification SOA |
| :--- | :---: | :--- | :--- |
| **`AppointmentWebService`** (Module A) | **SOAP** (`/ws/appointments`) | `requestAppointment`<br>`acceptAppointment`<br>`rejectAppointment`<br>`cancelAppointment`<br>`getOwnerAppointments`<br>`getVetAppointments` | Processus métier formel à **machine à états stricte** (`PENDING` → `ACCEPTED`/`REJECTED`/`CANCELLED`), règles critiques de conflit horaire et délai 24 h, contrat typé **WSDL/XSD** et erreurs métier normalisées via **`SOAPFault`**, testable indépendamment sous **SoapUI**. |
| **Auth & Profils** | **REST** (`/api/auth/*`) | `POST /register`, `POST /login`, `GET /me` | Échange JSON standard avec retour du jeton d'authentification. |
| **Animaux & Dossiers médicaux** (Module A) | **REST** (`/api/animals/*`) | `GET/POST/PUT/DELETE /api/animals`<br>`GET/PUT /api/animals/{id}/medical-record`<br>`POST /api/animals/{id}/vaccinations`<br>`POST /api/animals/{id}/treatments` | Ressources hiérarchiques naturelles en REST ; lecture/écriture orientée ressources. |
| **Catalogue XML** (Transverse) | **REST** (`/api/catalog/*`) | `GET /api/catalog/species`<br>`GET /api/catalog/species/{code}/breeds`<br>`GET /api/catalog/species/{code}/vaccines` | Exposition JSON légère pour alimenter les listes déroulantes HTML/JS à partir du XML interrogé par XPath. |
| **Adoption & Demandes** (Module B) | **REST** (`/api/adoptions/*`) | `GET/POST/PUT /api/adoptions`<br>`POST /api/adoptions/{id}/photo`<br>`PATCH /api/adoptions/{id}/status`<br>`POST /api/adoptions/{id}/requests`<br>`GET /api/adoptions/{id}/requests`<br>`PATCH /api/adoption-requests/{reqId}/decision`<br>`PATCH /api/adoption-requests/{reqId}/cancel` | Recherche multi-critères par query params (`?species=&city=`), upload binaire `multipart/form-data`, manipulation directe des ressources d'annonce et demandes sans multiplier les clients XML côté JS. |
| **Perdus & Retrouvés** (Module C) | **REST** (`/api/lost-found/*`) | `GET/POST/PUT /api/lost-found`<br>`POST /api/lost-found/{id}/photo`<br>`PATCH /api/lost-found/{id}/status` | Recherche filtrée (`?type=LOST&location=&status=`) et upload photo. |
| **Administration** (Module D) | **REST** (`/api/admin/*`) | `GET/PATCH /api/admin/users/{id}/status`<br>`POST/PUT /api/admin/veterinarians`<br>`GET /api/admin/moderation/pending`<br>`PATCH /api/admin/adoptions/{id}/moderation`<br>`PATCH /api/admin/lost-found/{id}/moderation`<br>`GET /api/admin/stats` | Gestion tabulaire, actions de modération et agrégats statistiques JSON pour le tableau de bord. |

---

## 3. Données XML, validation XSD et interrogation XPath

### 3.1 Référentiel métier XML : `pawcare-catalog.xml`
Le fichier XML contient les données de référence stables partagées par les Modules A, B et C :
- **Espèces (`<species code="..." name="..."/>`)** : ex. `DOG` (Chien), `CAT` (Chat), `RABBIT` (Lapin), `BIRD` (Oiseau).
- **Races (`<breeds><breed code="..." name="..." sizeCategory="..."/></breeds>`)** : rattachées à chaque espèce (`SMALL`, `MEDIUM`, `LARGE`, `N_A`).
- **Protocoles vaccinaux (`<vaccineProtocols><protocol vaccineCode="..." name="..." recommendedAgeWeeks="..." boosterIntervalMonths="..." mandatory="..."/></vaccineProtocols>`)** : protocoles recommandés ou obligatoires par espèce.

### 3.2 Règles de validation XSD (`pawcare-catalog.xsd`)
Validation exécutée via `javax.xml.validation.SchemaFactory` (`W3C_XML_SCHEMA_NS_URI`) au chargement du service XML :
- Contrainte de structure hiérarchique stricte (`catalog` → `species+` → `breeds` + `vaccineProtocols`).
- Typage fort : `xs:positiveInteger` pour `recommendedAgeWeeks` et `boosterIntervalMonths`, `xs:boolean` pour `mandatory`.
- Énumération stricte sur `sizeCategory` (`SMALL`, `MEDIUM`, `LARGE`, `N_A`).
- Expression régulière sur les codes (`[A-Z0-9_]{2,30}`).
- Contraintes d'unicité `xs:unique` sur `@code` des espèces et `@vaccineCode` au sein d'une espèce.

### 3.3 Requêtes XPath exploitées par l'application (JAXP `XPathFactory`)
1. **Lister toutes les espèces** : `/catalog/species`
2. **Lister les races d'une espèce (Modules A, B, C)** : `/catalog/species[@code='DOG']/breeds/breed`
3. **Vérifier la validité d'un couple `(espèce, race)` avant insertion/mise à jour SQL** :
   `boolean(/catalog/species[@code=$speciesCode]/breeds/breed[@code=$breedCode])`
4. **Extraire les vaccins recommandés ou obligatoires pour l'espèce d'un animal (Module A)** :
   `/catalog/species[@code=$speciesCode]/vaccineProtocols/protocol[@mandatory='true']`
5. **Vérifier l'existence d'un code vaccin lors de la saisie vétérinaire** :
   `boolean(/catalog/species[@code=$speciesCode]/vaccineProtocols/protocol[@vaccineCode=$vaccineCode])`

### 3.4 Extension optionnelle (Module A) : Export XML du passeport médical
Si le planning le permet en fin de Phase 3, un endpoint `GET /api/animals/{id}/medical-passport.xml` peut sérialiser en XML (via JAXB) l'identité et l'historique médical d'un animal, validé par un schéma `medical-passport.xsd`.
