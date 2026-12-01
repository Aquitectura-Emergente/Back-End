<#
.SYNOPSIS
  Levanta AI Forecasting (:8090) y el monolito (:8080) en local SIN MySQL: los dos con H2 en
  memoria, cada uno en su propia ventana de PowerShell.

.DESCRIPTION
  Para quien no tiene MySQL instalado. Cada proceso usa su propia base H2 en memoria
  (ddl-auto=create-drop, Flyway apagado, dialecto H2): al cerrar la ventana se pierde todo y el
  siguiente arranque vuelve a sembrar. H2 está en el pom con scope test, por eso se arranca con
  -Dspring-boot.run.useTestClasspath=true (el perfil 'test' NO se activa: las propiedades de
  src/test/resources no se cargan).

  - AI Forecasting: perfil dev. Si se elige, recibe la clave de Gemini desde el portapapeles
    (solo él: al monolito se le pasa vacía) y EMSAFE_AIFORECASTING_LLM_ENABLED=true.
  - Monolito: perfil dev, emsafe.ai-forecasting.seed-demo=true (Quantum: Carlos Rojas y los
    demás operarios, 60 jornadas cerradas cada uno) y EMSAFE_AI_FORECASTING_URL=http://localhost:8090.
    MQTT apagado salvo con -ConMqtt (sin broker, el cliente reintenta y llena el log).

  La configuración se pasa por SPRING_APPLICATION_JSON y variables de entorno que heredan las
  ventanas nuevas; al terminar, el script deja el entorno de ESTA consola como estaba. La clave
  de Gemini nunca se imprime ni se escribe en disco.

  Orden: AI Forecasting primero, para que el relay del monolito le entregue los eventos de la
  semilla nada más arrancar (si no, quedan pendientes en el outbox y se reintentan).

.PARAMETER Gemini
  'preguntar' (por defecto), 'si' (usa el portapapeles sin preguntar) o 'no'.

.PARAMETER ConMqtt
  Deja el cliente MQTT del monolito encendido (hace falta un broker en localhost:1883).

.PARAMETER JavaHome
  JDK con el que se compila. Por defecto el JDK 17 (con JDK 23+ Lombok no se ejecuta).

.EXAMPLE
  .\scripts\run-local-h2.ps1
  .\scripts\run-local-h2.ps1 -Gemini no
#>
param(
    [ValidateSet("preguntar", "si", "no")]
    [string]$Gemini = "preguntar",
    [switch]$ConMqtt,
    [string]$JavaHome = "C:\Program Files\Java\jdk-17"
)

$ErrorActionPreference = "Stop"
$backEnd = Split-Path -Parent $PSScriptRoot

foreach ($port in 8080, 8090) {
    if (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue) {
        throw "El puerto $port ya está ocupado. Para el proceso que lo usa antes de seguir (un backend viejo da falsos errores)."
    }
}
if (-not (Test-Path (Join-Path $JavaHome "bin\java.exe"))) {
    throw "No encuentro un JDK en '$JavaHome'. Pasa -JavaHome con la ruta de un JDK 17."
}

# ── Clave de Gemini (opcional, solo para AI Forecasting) ─────────────────────
$geminiKey = ""
if ($Gemini -eq "preguntar") {
    $answer = Read-Host "¿Activar Gemini en AI Forecasting con la clave que tienes en el portapapeles? (s/N)"
    if ($answer -match '^(s|si|sí|y|yes)$') { $Gemini = "si" } else { $Gemini = "no" }
}
if ($Gemini -eq "si") {
    $geminiKey = (Get-Clipboard -Raw)
    if ($geminiKey) { $geminiKey = $geminiKey.Trim() }
    if (-not $geminiKey -or $geminiKey -match '\s') {
        throw "El portapapeles no contiene una clave de Gemini válida (vacío o con espacios). Copia la clave y vuelve a intentarlo."
    }
    Write-Host "Gemini: clave leída del portapapeles ($($geminiKey.Length) caracteres). Solo la recibe AI Forecasting."
} else {
    Write-Host "Gemini: apagado. AI Forecasting usará las reglas automáticas (plantillas)."
}

# ── Utilidades ───────────────────────────────────────────────────────────────
function Start-Window([string]$title, [string]$command) {
    Start-Process powershell -ArgumentList "-NoExit", "-Command",
        "`$Host.UI.RawUI.WindowTitle='$title'; Set-Location '$backEnd'; $command"
}

function Wait-Port([int]$port, [string]$name) {
    Write-Host "Esperando: $name en :$port ..." -NoNewline
    for ($i = 0; $i -lt 300; $i++) {
        if (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue) {
            Write-Host " listo"; return
        }
        Start-Sleep -Seconds 1
    }
    throw "$name no abrió el puerto $port en 5 minutos: mira su ventana."
}

function New-H2Json([string]$db, [hashtable]$extra) {
    $props = [ordered]@{
        "spring.datasource.url"                     = "jdbc:h2:mem:${db};DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE"
        "spring.datasource.driver-class-name"       = "org.h2.Driver"
        "spring.datasource.username"                = "sa"
        "spring.datasource.password"                = ""
        "spring.jpa.hibernate.ddl-auto"             = "create-drop"
        "spring.jpa.database-platform"              = "org.hibernate.dialect.H2Dialect"
        "spring.jpa.properties.hibernate.dialect"   = "org.hibernate.dialect.H2Dialect"
        "spring.jpa.show-sql"                       = "false"
        "spring.flyway.enabled"                     = "false"
    }
    foreach ($k in $extra.Keys) { $props[$k] = $extra[$k] }
    return ($props | ConvertTo-Json -Compress)
}

# Variables que el script toca: se guardan para restaurarlas al final.
$touched = "JAVA_HOME", "SPRING_PROFILES_ACTIVE", "SPRING_APPLICATION_JSON", "GEMINI_API_KEY",
           "EMSAFE_AIFORECASTING_LLM_ENABLED", "EMSAFE_AI_FORECASTING_URL", "EMSAFE_MONOLITH_URL",
           "EMSAFE_MQTT_ENABLED", "JWT_SECRET"
$saved = @{}
foreach ($v in $touched) { $saved[$v] = [Environment]::GetEnvironmentVariable($v, "Process") }

$mvnRun = ".\mvnw -q '-Dspring-boot.run.useTestClasspath=true'"

try {
    $env:JAVA_HOME = $JavaHome
    $env:SPRING_PROFILES_ACTIVE = "dev"
    # Sin JWT_SECRET: los dos toman el mismo secreto de desarrollo de su application-dev.
    Remove-Item Env:JWT_SECRET -ErrorAction SilentlyContinue

    # ── 1) AI Forecasting ────────────────────────────────────────────────────
    $env:SPRING_APPLICATION_JSON = New-H2Json "emsafe_aiforecasting" @{}
    $env:EMSAFE_MONOLITH_URL = "http://localhost:8080"
    if ($geminiKey) {
        $env:GEMINI_API_KEY = $geminiKey
        $env:EMSAFE_AIFORECASTING_LLM_ENABLED = "true"
    } else {
        Remove-Item Env:GEMINI_API_KEY -ErrorAction SilentlyContinue
        $env:EMSAFE_AIFORECASTING_LLM_ENABLED = "false"
    }
    Start-Window "EMSafe AI Forecasting :8090 (H2)" "$mvnRun -f services\ai-forecasting\pom.xml spring-boot:run"

    # La clave sale del entorno de esta consola en cuanto la ventana la ha heredado.
    Remove-Item Env:GEMINI_API_KEY -ErrorAction SilentlyContinue
    Remove-Item Env:EMSAFE_AIFORECASTING_LLM_ENABLED -ErrorAction SilentlyContinue
    $geminiKey = $null

    Wait-Port 8090 "AI Forecasting"

    # ── 2) Monolito ──────────────────────────────────────────────────────────
    $env:SPRING_APPLICATION_JSON = New-H2Json "emsafe_db" @{ "emsafe.ai-forecasting.seed-demo" = "true" }
    $env:EMSAFE_AI_FORECASTING_URL = "http://localhost:8090"
    $env:EMSAFE_MQTT_ENABLED = if ($ConMqtt) { "true" } else { "false" }
    Remove-Item Env:EMSAFE_MONOLITH_URL -ErrorAction SilentlyContinue
    # Astra (chat del portal) también lee GEMINI_API_KEY: vacía a propósito, la clave es solo de AI Forecasting.
    $env:GEMINI_API_KEY = ""
    Start-Window "EMSafe monolito :8080 (H2)" "$mvnRun spring-boot:run"
    Wait-Port 8080 "monolito"
}
finally {
    foreach ($v in $touched) { [Environment]::SetEnvironmentVariable($v, $saved[$v], "Process") }
}

Write-Host ""
Write-Host "Arriba (H2 en memoria: al cerrar una ventana se pierden sus datos):"
Write-Host "  monolito       http://localhost:8080/swagger-ui/index.html"
Write-Host "  AI Forecasting http://localhost:8090/swagger-ui/index.html   (GET /health)"
Write-Host "  Consola H2: no expuesta; los datos se ven por la API."
Write-Host "La semilla tarda unos segundos más tras abrir el puerto; busca 'AI Forecasting demo seed:' en la ventana del monolito."
Write-Host "Portal: en la carpeta del Front-End, npm start  ->  http://localhost:4200  (SSO: sso@quantumdyn.com)"
Write-Host "Para bajar todo: cierra las dos ventanas (Ctrl+C en cada una)."
Write-Host "Ojo: no selecciones texto dentro de esas ventanas. PowerShell pausa el proceso mientras hay una selección"
Write-Host "y el servicio deja de responder; pulsa Esc (o clic derecho) en la ventana para reanudarlo."
