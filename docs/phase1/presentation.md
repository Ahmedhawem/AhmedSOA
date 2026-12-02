# PawCare — Présentation, problématique et socle technique

## 1. Présentation générale et problématique

### 1.1 Contexte et présentation du projet
**PawCare** est une plateforme Web de gestion et de protection des animaux domestiques réalisée dans le cadre d'un mini-projet universitaire sur les **architectures orientées services (SOA)** par un binôme d'étudiants.

L'application réunit au sein d'un même écosystème quatre modules complémentaires :
1. **Module A — Gestion des soins vétérinaires** : comptes propriétaires et vétérinaires, gestion des animaux, dossiers médicaux, vaccinations, traitements et workflow complet des rendez-vous.
2. **Module B — Adoption** : publication d'annonces d'adoption, recherche multi-critères, gestion des demandes d'adoption et transfert de propriété de l'animal.
3. **Module C — Animaux perdus et retrouvés** : déclaration avec photo, description, date et localisation, recherche et suivi du statut (`LOST`/`FOUND` → `RECOVERED` → `CLOSED`).
4. **Module D — Administration** : gestion des utilisateurs et vétérinaires, modération *a priori* des annonces et signalements, consultation des statistiques principales.

### 1.2 Problématique
Dans la pratique courante, le suivi des animaux domestiques souffre d'une forte fragmentation :
- **Sur le plan métier** : les carnets de santé et rendez-vous vétérinaires sont gérés indépendamment des initiatives de protection animale (annonces d'adoption, avis de recherche d'animaux perdus), ce qui nuit à la traçabilité (historique médical lors d'une adoption, fiabilité des annonces publiées, validation des rendez-vous).
- **Sur le plan technique (SOA)** : comment concevoir une application Web Java modulaire qui combine de manière cohérente et justifiée un service **SOAP** (contrat formel WSDL/XSD pour un workflow critique), des services **REST** (ressources métier JSON, recherche et upload média), des traitements **XML/XSD/XPath** (référentiel métier validé) et une base de données relationnelle **MySQL 8** en **JDBC pur**, tout en restant réaliste pour un binôme de deux étudiants ?

---

## 2. Socle technique validé et vérification de compatibilité

### 2.1 Pile technologique retenue

| Composant | Technologie validée | Rôle dans PawCare |
| :--- | :--- | :--- |
| **Frontend** | HTML5, CSS3, JavaScript Vanilla | Interface Web responsive multi-rôles, appels REST (`fetch` JSON) et SOAP (enveloppes XML). |
| **Langage & Build** | Java 17 + Maven (packaging `war`) | Compilation, gestion des dépendances et empaquetage applicatif. |
| **Serveur d'application** | **Apache Tomcat 10.1+** | Conteneur Servlet 6.0 / Jakarta EE 10 (espace de noms `jakarta.*`). |
| **Base de données** | **MySQL 8** | Persistance relationnelle (`utf8mb4`, contraintes `CHECK` et clés étrangères). |
| **Accès aux données SQL** | **JDBC avec `PreparedStatement`** | Couche DAO explicite, requêtes paramétrées et transactions manuelles (`commit`/`rollback`). |
| **Services REST** | **Jersey 3.x** (`3.1.x`) | Implémentation JAX-RS 3.1 (`jakarta.ws.rs.*`), JSON (Jackson) et upload `multipart`. |
| **Service SOAP** | **Jakarta XML Web Services 4.0** | Implémentation **Eclipse Metro (`jaxws-rt` 4.0.x)** recommandée sur Tomcat 10.1. |
| **XML / XSD / XPath** | **JAXP (JDK 17)** | Validation XSD (`SchemaFactory`) et requêtage XPath (`XPathFactory`) du référentiel métier. |
| **Sécurité** | **BCrypt** + filtre d'autorisation serveur | Hachage des mots de passe, authentification par jeton et contrôle RBAC/propriété côté serveur. |

### 2.2 Vérification de compatibilité (Tomcat 10.1 / Jersey 3.x / SOAP)

> [!IMPORTANT]
> Apache Tomcat 10.1 implémente **Jakarta EE 10 / Servlet 6.0** et impose exclusivement l'espace de noms **`jakarta.*`** (toute dépendance `javax.servlet.*`, `javax.ws.rs.*` ou `javax.xml.ws.*` provoquerait des erreurs `NoClassDefFoundError` ou des servlets ignorés).

#### Comparatif de l'implémentation SOAP sur Tomcat 10.1 : Metro vs Apache CXF

| Critère | **Eclipse Metro (`com.sun.xml.ws:jaxws-rt` 4.0.x)** *(Recommandé)* | **Apache CXF (`4.0.x`)** |
| :--- | :--- | :--- |
| **Compatibilité Jakarta EE 10 / Tomcat 10.1** | Oui (`jakarta.xml.ws-api` 4.0.x + `jakarta.servlet-api` 6.0.0 `provided`). | Oui (`cxf-rt-frontend-jaxws` + `cxf-rt-transports-http` 4.0.x). |
| **Dépendances tierces** | Légère, **aucune dépendance à Spring** (`WEB-INF/sun-jaxws.xml` + `WSServlet` / `WSServletContextListener`). | Configuration standard basée sur **Spring Framework 6+** (`cxf-servlet.xml`), sauf configuration manuelle via `CXFNonSpringServlet`. |
| **Cohabitation avec Jersey 3.1.x** | Bonne dans un même WAR, sous réserve d'aligner `jakarta.xml.bind-api` (4.0.x) et `jakarta.activation-api` (2.1.x). | Risque plus élevé de conflits de dépendances (Jackson/Woodstox/JAXB/Spring) dans un WAR mixte Jersey + CXF. |
| **Adaptabilité binôme étudiant** | Simple à configurer, proche du standard JAX-WS pur enseigné en cours. | Plus lourde à déboguer en environnement sans Spring Boot. |

**Conclusion technique :**
- **Implémentation SOAP retenue : Eclipse Metro (`com.sun.xml.ws:jaxws-rt` 4.0.2 + `jakarta.xml.ws:jakarta.xml.ws-api` 4.0.2)**.
- **Implémentation REST retenue : Jersey 3.1.x** (`jersey-container-servlet`, `jersey-server`, `jersey-hk2`, `jersey-media-json-jackson`, `jersey-media-multipart`).
- **Point de contrôle à réaliser dès l'initialisation Maven (Phase 2)** : exécuter `mvn dependency:tree` pour vérifier l'absence de doublons `javax.*` et l'alignement de `jakarta.xml.bind-api` (`4.0.x`) et `jakarta.activation-api` (`2.1.x`), puis tester conjointement un endpoint REST `/api/...` et un contrat `?wsdl` sur Tomcat 10.1.

### 2.3 Vérification de faisabilité pour deux étudiants
Le périmètre corrigé reste réaliste pour un binôme :
1. **Un seul service SOAP** (`AppointmentWebService`) concentre l'effort de modélisation WSDL/XSD/SOAPFault sur le workflow le plus riche (rendez-vous vétérinaires), tandis que les autres modules utilisent **REST + JSON**, beaucoup plus rapides à consommer depuis HTML/JS Vanilla.
2. **JDBC avec `PreparedStatement`** évite la courbe d'apprentissage et les effets de bord d'un ORM (Hibernate), tout en donnant un contrôle total sur les transactions (ex. transfert de propriété lors de l'adoption).
3. **HTML/CSS/JS Vanilla** sans outil de build frontend (pas de Node/React/Angular) réduit la complexité de déploiement : le frontend peut être servi directement par le même WAR Tomcat 10.1 (zéro problème CORS en production locale).
