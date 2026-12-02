# Local Tomcat startup

Use `scripts/start-pawcare-tomcat.ps1` from the outer PawCare project. It sets
`JAVA_HOME` to the installed JDK 25.0.2 and `CATALINA_HOME`/`CATALINA_BASE` to
the configured Tomcat 10.1.62 directory, validates required settings, and runs
Tomcat in the same PowerShell process so the child JVM inherits them.

The application reads these settings in this order:

| Setting | JVM property (highest priority) | Environment variable | Default |
| --- | --- | --- | --- |
| MySQL URL | `pawcare.db.url` | `PAWCARE_DB_URL` | Local PawCare MySQL URL in `AppConfig` |
| MySQL username | `pawcare.db.user` | `PAWCARE_DB_USER` | Required |
| MySQL password | `pawcare.db.password` | `PAWCARE_DB_PASSWORD` | Required |
| Authentication HMAC key | `pawcare.auth.secret` | `PAWCARE_AUTH_SECRET` | Required; minimum 32 UTF-8 bytes |

The startup script asks for a missing MySQL username (default `pawcare_app`),
then prompts for a missing database password and HMAC key using masked input.
It does not save these values in the project. Supply the existing `pawcare_app`
password that you use with MySQL Workbench; PawCare cannot recover it. For the
HMAC key, type a long random value of at least 32 UTF-8 bytes, preferably
generated and stored in a password manager. Do not reuse the MySQL password.

The script stops if PawCare `-D` overrides are present in `JAVA_OPTS` or
`CATALINA_OPTS`, since JVM properties override environment variables. Remove
those overrides from the current shell before retrying. It also refuses to
start if port 8080 already responds and will not stop or alter that instance.

Launch in PowerShell:

```powershell
Set-Location 'C:\Users\ASUS TUF\Desktop\PawCare'
.\scripts\start-pawcare-tomcat.ps1
```

The process runs in the foreground. Keep that PowerShell window open while
using Tomcat; press Ctrl+C there when you intentionally want to stop this
foreground instance. The script does not alter Tomcat's service or configuration.
