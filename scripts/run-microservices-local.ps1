<#
.SYNOPSIS
  Levanta en local los tres desplegables de EMSafe: monolito (:8080), AI Forecasting (:8090) e
  ingesta MQTT (:8091), cada uno en su propia ventana de PowerShell.

.DESCRIPTION
  Requisitos: MySQL nativo en :3306 (root/root, base emsafe_db) y un broker MQTT (Mosquitto en
  :1883 por defecto). AI Forecasting crea su propia base (emsafe_aiforecasting) la primera vez.

  Orden: AI Forecasting -> monolito -> ingesta. El monolito arranca con el perfil
  'ingestion-remote': NO se suscribe a MQTT (eso lo hace el servicio de ingesta) pero sí publica
  la config de los dosímetros y las órdenes del enchufe.

.PARAMETER MigrarDatosAf
  Copia una vez las tablas af_* de emsafe_db a emsafe_aiforecasting (evaluaciones, snapshots y
  outbox que AI Forecasting tenía cuando vivía en el monolito). Idempotente: solo copia si la base
  nueva está vacía.

.PARAMETER MqttHost / MqttPort / MqttTls / MqttUser / MqttPassword
  Para probar contra EMQX en vez de Mosquitto. La ingesta y el monolito usan el mismo broker.

.EXAMPLE
  .\scripts\run-microservices-local.ps1
  .\scripts\run-microservices-local.ps1 -MigrarDatosAf
#>
param(
    [switch]$MigrarDatosAf,
    [string]$MqttHost = "localhost",
    [int]$MqttPort = 1883,
    [switch]$MqttTls,
    [string]$MqttUser = "",
    [string]$MqttPassword = ""
)

$ErrorActionPreference = "Stop"
$backEnd = Split-Path -Parent $PSScriptRoot
$mysql = "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe"
# El secreto de DESARROLLO del monolito (application-dev.properties). Nunca el de prod.
$devJwt = "ZW1zYWZlLXNlY3JldC1rZXktZm9yLWRldi1vbmx5LW5lZWRzLTMyLWJ5dGVzLW1pbmltdW0h"
$tls = if ($MqttTls) { "true" } else { "false" }

foreach ($port in 8080, 8090, 8091) {
    if (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue) {
        throw "El puerto $port ya está ocupado. Para el proceso que lo usa antes de seguir (un backend viejo da falsos errores)."
    }
}

function Start-Window([string]$title, [string]$command) {
    Start-Process powershell -ArgumentList "-NoExit", "-Command", "`$Host.UI.RawUI.WindowTitle='$title'; Set-Location '$backEnd'; $command"
}

function Wait-Port([int]$port, [string]$name) {
    Write-Host "Esperando a $name en :$port ..." -NoNewline
    for ($i = 0; $i -lt 180; $i++) {
        if (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue) {
            Write-Host " listo"; return
        }
        Start-Sleep -Seconds 1
    }
    throw "$name no abrió el puerto $port en 3 minutos: mira su ventana."
}

# 1) AI Forecasting (su Flyway crea emsafe_aiforecasting)
Start-Window "EMSafe AI Forecasting :8090" ".\mvnw -f services\ai-forecasting\pom.xml spring-boot:run"
Wait-Port 8090 "AI Forecasting"

if ($MigrarDatosAf) {
    # La clave por variable de entorno: en la línea de comandos mysql avisa por stderr, y en
    # PowerShell 5.1 con ErrorActionPreference=Stop ese aviso aborta el script.
    $env:MYSQL_PWD = 'root'
    $pending = & $mysql -uroot -N -e "SELECT COUNT(*) FROM emsafe_aiforecasting.af_processed_message;" 2>$null
    if ([int]$pending -eq 0) {
        foreach ($t in "af_worker_exposure_snapshot", "af_preventive_assessment", "af_outbox", "af_processed_message") {
            & $mysql -uroot -e "INSERT INTO emsafe_aiforecasting.$t SELECT * FROM emsafe_db.$t;" 2>$null
            $n = & $mysql -uroot -N -e "SELECT COUNT(*) FROM emsafe_aiforecasting.$t;" 2>$null
            Write-Host "  $t -> $n filas"
        }
    } else {
        Write-Host "  emsafe_aiforecasting ya tiene datos: no se copia nada."
    }
}

# 2) Monolito: entrega eventos a AI Forecasting (:8090) y recibe la ingesta por /internal
$mono = "`$env:SPRING_PROFILES_ACTIVE='dev,ingestion-remote'; `$env:EMSAFE_MQTT_ENABLED='true'; " +
        "`$env:EMSAFE_MQTT_HOST='$MqttHost'; `$env:EMSAFE_MQTT_PORT='$MqttPort'; `$env:EMSAFE_MQTT_TLS='$tls'; " +
        "`$env:EMSAFE_MQTT_USERNAME='$MqttUser'; `$env:EMSAFE_MQTT_PASSWORD='$MqttPassword'; " +
        "`$env:EMSAFE_AI_FORECASTING_URL='http://localhost:8090'; .\mvnw spring-boot:run"
Start-Window "EMSafe monolito :8080" $mono
Wait-Port 8080 "el monolito"

# 3) Ingesta MQTT -> monolito
$ing = "`$env:JWT_SECRET='$devJwt'; `$env:EMSAFE_MONOLITH_URL='http://localhost:8080'; " +
       "`$env:EMSAFE_MQTT_HOST='$MqttHost'; `$env:EMSAFE_MQTT_PORT='$MqttPort'; `$env:EMSAFE_MQTT_TLS='$tls'; " +
       "`$env:EMSAFE_MQTT_USERNAME='$MqttUser'; `$env:EMSAFE_MQTT_PASSWORD='$MqttPassword'; " +
       ".\mvnw -f services\ingestion\pom.xml spring-boot:run"
Start-Window "EMSafe ingesta :8091" $ing
Wait-Port 8091 "la ingesta"

Write-Host ""
Write-Host "Todo arriba:"
Write-Host "  monolito       http://localhost:8080/swagger-ui/index.html"
Write-Host "  AI Forecasting http://localhost:8090/swagger-ui/index.html   (GET /health)"
Write-Host "  ingesta        http://localhost:8091/status                 (contadores de entrega)"
Write-Host "Portal: cd ..\Front-End; npm start  ->  http://localhost:4200"
Write-Host "Para bajar todo: cierra las tres ventanas (Ctrl+C en cada una)."
