[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$javaHome = 'C:\Program Files\Java\jdk-25.0.2'
$mavenFallback = 'C:\Program Files\JetBrains\IntelliJ IDEA 2026.1.3\plugins\maven\lib\maven3\bin\mvn.cmd'
$managedNames = @('JAVA_HOME', 'PATH', 'PAWCARE_DB_URL', 'PAWCARE_DB_USER', 'PAWCARE_DB_PASSWORD', 'PAWCARE_JDBC_INTEGRATION_TEST')
$original = @{}
foreach ($name in $managedNames) {
    $original[$name] = [Environment]::GetEnvironmentVariable($name, [EnvironmentVariableTarget]::Process)
}

function Convert-SecureInputToString {
    param([Parameter(Mandatory = $true)][Security.SecureString] $Value)
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Value)
    try { [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
}

function Read-RequiredSecret {
    $secure = Read-Host -Prompt 'MySQL password for pawcare_app (hidden input)' -AsSecureString
    try { $value = Convert-SecureInputToString -Value $secure }
    finally { $secure.Dispose() }
    if ([string]::IsNullOrWhiteSpace($value)) { throw 'A non-empty MySQL password is required; no connection was attempted.' }
    return $value
}

if (-not (Test-Path -LiteralPath (Join-Path $javaHome 'bin\java.exe') -PathType Leaf)) {
    throw "JDK 25.0.2 not found: $javaHome"
}
$maven = Get-Command mvn.cmd -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty Source
if (-not $maven -and (Test-Path -LiteralPath $mavenFallback -PathType Leaf)) { $maven = $mavenFallback }
if (-not $maven) { throw 'mvn.cmd was not found. Install/use the project Maven installation, then retry.' }

$overridePattern = '(?i)(?:^|\s)-D(?:pawcare\.db\.(?:url|user|password)|pawcare\.auth\.secret)(?:=|\s|$)'
foreach ($name in @('JAVA_OPTS', 'CATALINA_OPTS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'MAVEN_OPTS')) {
    $options = [Environment]::GetEnvironmentVariable($name, [EnvironmentVariableTarget]::Process)
    if ($options -and $options -match $overridePattern) {
        throw "A PawCare JVM property override exists in $name. Remove it from this PowerShell session and retry; its value is not displayed."
    }
}

$dbUser = 'pawcare_app'
$dbPassword = Read-RequiredSecret

$exitCode = 1
Push-Location -LiteralPath $projectRoot
try {
    $env:JAVA_HOME = $javaHome
    $env:PATH = "$javaHome\bin;$env:PATH"
    $env:PAWCARE_DB_URL = 'jdbc:mysql://localhost:3306/pawcare?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8'
    $env:PAWCARE_DB_USER = $dbUser.Trim()
    $env:PAWCARE_DB_PASSWORD = $dbPassword
    $env:PAWCARE_JDBC_INTEGRATION_TEST = 'true'
    Write-Host 'Running the read-only JDBC check with the project Connector/J dependency. No credentials will be printed.'
    & $maven -B -ntp '-Dtest=DatabaseConfigIntegrationTest' test
    $exitCode = $LASTEXITCODE
}
finally {
    try { Pop-Location }
    finally {
        foreach ($name in $managedNames) {
            [Environment]::SetEnvironmentVariable($name, $original[$name], [EnvironmentVariableTarget]::Process)
        }
    }
}
exit $exitCode
