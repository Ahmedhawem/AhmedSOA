[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
$tomcatHome = 'C:\server\tomcat-10.1.62\apache-tomcat-10.1.62'
$javaHome = 'C:\Program Files\Java\jdk-25.0.2'
$mavenFallback = 'C:\Program Files\JetBrains\IntelliJ IDEA 2026.1.3\plugins\maven\lib\maven3\bin\mvn.cmd'
$catalina = Join-Path $tomcatHome 'bin\catalina.bat'
$managedEnvironmentNames = @(
    'JAVA_HOME', 'CATALINA_HOME', 'CATALINA_BASE', 'PATH',
    'PAWCARE_DB_URL', 'PAWCARE_DB_USER', 'PAWCARE_DB_PASSWORD', 'PAWCARE_AUTH_SECRET',
    'PAWCARE_JDBC_INTEGRATION_TEST'
)
$originalEnvironment = @{}
foreach ($name in $managedEnvironmentNames) {
    $originalEnvironment[$name] = [Environment]::GetEnvironmentVariable($name, [EnvironmentVariableTarget]::Process)
}

function Convert-SecureInputToString {
    param([Parameter(Mandatory = $true)][Security.SecureString] $Value)
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Value)
    try {
        return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)
    }
    finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer)
    }
}

function Read-RequiredSecret {
    param([Parameter(Mandatory = $true)][string] $Prompt)
    $secureValue = Read-Host -Prompt $Prompt -AsSecureString
    try {
        $plainValue = Convert-SecureInputToString -Value $secureValue
    }
    finally {
        $secureValue.Dispose()
    }
    if ([string]::IsNullOrWhiteSpace($plainValue)) {
        throw "Required value is missing. Tomcat was not started."
    }
    return $plainValue
}

function Test-PortListening {
    param([int] $Port)
    $client = [System.Net.Sockets.TcpClient]::new()
    try {
        $pending = $client.BeginConnect('127.0.0.1', $Port, $null, $null)
        if (-not $pending.AsyncWaitHandle.WaitOne(500)) { return $false }
        $client.EndConnect($pending)
        return $client.Connected
    }
    catch {
        return $false
    }
    finally {
        $client.Dispose()
    }
}

if (-not (Test-Path -LiteralPath $tomcatHome -PathType Container)) {
    throw "Tomcat introuvable : $tomcatHome"
}
if (-not (Test-Path -LiteralPath $catalina -PathType Leaf)) {
    throw "Script catalina.bat introuvable : $catalina"
}
if (-not (Test-Path -LiteralPath $javaHome -PathType Container) -or
    -not (Test-Path -LiteralPath (Join-Path $javaHome 'bin\java.exe') -PathType Leaf)) {
    throw "JDK 25.0.2 introuvable : $javaHome"
}

# System properties override environment variables in AppConfig. Stop if the
# Tomcat JVM options contain PawCare overrides rather than silently using them.
$pawcarePropertyPattern = '(?i)(?:^|[\s"''])-D(?:pawcare\.db\.(?:url|user|password)|pawcare\.auth\.secret)(?:=|\s|$)'
foreach ($optionName in @('JAVA_OPTS', 'CATALINA_OPTS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'MAVEN_OPTS', 'MAVEN_ARGS')) {
    $options = [Environment]::GetEnvironmentVariable($optionName, 'Process')
    if ($options -and $options -match $pawcarePropertyPattern) {
        throw "Des options JVM PawCare sont deja definies dans $optionName. Retirez ces -D PawCare de cette session puis relancez le script; leurs valeurs ont priorite sur l'environnement."
    }
}

if (Test-PortListening -Port 8080) {
    throw "Port 8080 is already responding. This script will not change or stop an existing Tomcat instance; check it before retrying."
}

$dbUrl = 'jdbc:mysql://localhost:3306/pawcare?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8'
$dbUser = 'pawcare_app'
# Never reuse a possibly stale inherited password. Prompt for the same credential
# that the preflight and the Tomcat child process will use.
$dbPassword = Read-RequiredSecret -Prompt 'MySQL password for pawcare_app (hidden input)'
$authSecret = $env:PAWCARE_AUTH_SECRET
if ([string]::IsNullOrWhiteSpace($authSecret)) {
    $authSecret = Read-RequiredSecret -Prompt 'PawCare HMAC secret (hidden input, at least 32 UTF-8 bytes)'
}
if ([Text.Encoding]::UTF8.GetByteCount($authSecret) -lt 32) {
    throw "PAWCARE_AUTH_SECRET must contain at least 32 UTF-8 bytes. Tomcat was not started."
}

Push-Location -LiteralPath $projectRoot
$tomcatExitCode = 1
try {
    $env:JAVA_HOME = $javaHome
    $env:CATALINA_HOME = $tomcatHome
    $env:CATALINA_BASE = $tomcatHome
    $env:PATH = "$javaHome\bin;$env:PATH"
    $env:PAWCARE_DB_USER = $dbUser
    $env:PAWCARE_DB_PASSWORD = $dbPassword
    $env:PAWCARE_AUTH_SECRET = $authSecret
    $env:PAWCARE_DB_URL = $dbUrl

    $maven = Get-Command mvn.cmd -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty Source
    if (-not $maven -and (Test-Path -LiteralPath $mavenFallback -PathType Leaf)) { $maven = $mavenFallback }
    if (-not $maven) {
        throw 'mvn.cmd was not found. Tomcat was not started because the database credential preflight could not run.'
    }

    $env:PAWCARE_JDBC_INTEGRATION_TEST = 'true'
    Write-Host 'Checking MySQL credentials with a read-only JDBC query before starting Tomcat.'
    & $maven -B -ntp '-Dtest=DatabaseConfigIntegrationTest' test
    if ($LASTEXITCODE -ne 0) {
        throw 'The read-only JDBC preflight failed. Tomcat was not started; check the local MySQL configuration and try again.'
    }

    Write-Host "MySQL JDBC preflight passed. Starting Tomcat from $projectRoot with the same process configuration."
    Write-Host "Keep this window open while Tomcat is running. Secret values are never displayed."
    & $catalina run
    $tomcatExitCode = $LASTEXITCODE
}
finally {
    try {
        Pop-Location
    }
    finally {
        foreach ($name in $managedEnvironmentNames) {
            [Environment]::SetEnvironmentVariable($name, $originalEnvironment[$name], [EnvironmentVariableTarget]::Process)
        }
    }
}
exit $tomcatExitCode

