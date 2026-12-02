# PawCare — Configuration locale MySQL 8 & JDBC (Étape 2)

## 1. Initialisation de la base de données MySQL 8

Exécuter les scripts dans l'ordre suivant depuis la racine du projet :

```powershell
mysql -u root -p < sql/schema.sql
mysql -u root -p < sql/seed.sql
```

Vérification rapide des tables créées et des comptes insérés :

```sql
USE pawcare;
SHOW TABLES;
SELECT id, email, role, active FROM users;
SELECT user_id, license_number, specialty, available FROM veterinarian_profiles;
```

## 2. Comptes de démonstration (environnement local uniquement)

Les mots de passe ci-dessous correspondent aux hashes BCrypt insérés par `sql/seed.sql` :

| Rôle | Email | Mot de passe de test local |
| :--- | :--- | :--- |
| `ADMIN` | `admin@pawcare.local` | `Admin123!` |
| `VETERINARIAN` | `vet@pawcare.local` | `Vet123!` |
| `OWNER` | `owner@pawcare.local` | `Owner123!` |

> **Attention** : ces identifiants sont réservés exclusivement au développement et aux tests locaux. Ne jamais les réutiliser en production.

## 3. Paramètres de configuration (`AppConfig`)

`AppConfig` lit en priorité les **propriétés système Java** (`-D...`), puis les **variables d'environnement**. L'URL conserve une valeur locale MySQL par défaut, mais l'utilisateur et le mot de passe de la base sont obligatoires. Aucun compte ou mot de passe de base de données n'est intégré au code.

| Paramètre | Propriété système | Variable d'environnement | Valeur par défaut |
| :--- | :--- | :--- | :--- |
| URL JDBC | `pawcare.db.url` | `PAWCARE_DB_URL` | `jdbc:mysql://localhost:3306/pawcare?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8` |
| Utilisateur BDD (obligatoire) | `pawcare.db.user` | `PAWCARE_DB_USER` | Aucun — erreur de démarrage si absent |
| Mot de passe BDD (obligatoire) | `pawcare.db.password` | `PAWCARE_DB_PASSWORD` | Aucun — erreur de démarrage si absent |
| Secret jeton Bearer (obligatoire, 32 octets minimum) | `pawcare.auth.secret` | `PAWCARE_AUTH_SECRET` | Aucun |
| Durée vie jeton (min) | `pawcare.auth.tokenTtlMinutes` | `PAWCARE_AUTH_TOKEN_TTL_MINUTES` | `480` |
| Dossier photos externe | `pawcare.media.dir` | `PAWCARE_MEDIA_DIR` | `${user.home}/pawcare-uploads` |

## 4. Test manuel de la connexion JDBC

Une fois MySQL 8 démarré et les scripts exécutés :

```powershell
mvn -q compile
$env:PAWCARE_DB_USER = "pawcare_app"
$env:PAWCARE_DB_PASSWORD = "<mot de passe configuré pour pawcare_app>"
java -cp "target/classes;$env:USERPROFILE\.m2\repository\com\mysql\mysql-connector-j\8.4.0\mysql-connector-j-8.4.0.jar" `
  com.pawcare.config.DatabaseConfig
```

Ces variables ne sont jamais affichées par l'application. Les mêmes noms sont pris en charge par Tomcat au démarrage ; les propriétés système `-Dpawcare.db.user` et `-Dpawcare.db.password` restent également disponibles.
