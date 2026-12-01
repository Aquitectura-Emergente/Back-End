# Microservicios de EMSafe

Desde la rama `feat/microservicios` (2026-11-29) el backend son **tres desplegables**:

| Desplegable | Carpeta | Puerto local | Base de datos | Qué hace |
|---|---|---|---|---|
| **Monolito** | `/` (raíz del repo) | 8080 | `emsafe_db` | IAM, dosimetría, salud ocupacional, planta, dispositivos, radiación, alertas, field service, portal cliente |
| **AI Forecasting** | `services/ai-forecasting` | 8090 | `emsafe_aiforecasting` (propia) | Evaluación preventiva, proyecciones, analítica, Gemini |
| **Ingesta MQTT** | `services/ingestion` | 8091 | ninguna | Se suscribe al broker, valida el contrato y reenvía al monolito |

Cada servicio es un **proyecto Maven independiente**, no un módulo hijo. Tiene su propio `pom.xml`, su `Dockerfile`, su imagen y sus tests. Todos se construyen con el wrapper de la raíz:

```powershell
./mvnw -f services/ingestion/pom.xml test
./mvnw -f services/ai-forecasting/pom.xml test
```

## Arrancar todo en local

```powershell
.\scripts\run-microservices-local.ps1 -MigrarDatosAf   # la primera vez
.\scripts\run-microservices-local.ps1                  # las siguientes
```

Abre una ventana por proceso. Necesita el MySQL nativo (:3306, `root/root`) y Mosquitto (:1883). Para probar contra EMQX: `-MqttHost <host> -MqttPort 8883 -MqttTls -MqttUser <u> -MqttPassword <p>`.

`-MigrarDatosAf` copia una sola vez las tablas `af_*` de `emsafe_db` a `emsafe_aiforecasting`: son las evaluaciones que había cuando AI Forecasting vivía en el monolito.

## Cómo se hablan

```
Edge ──MQTT──► ingesta ──POST /internal/device-management/mqtt-messages──► monolito
                                                                       │
     dosimetría (outbox) ──POST /api/v1/ai-forecasting/inbox/*────────► AI Forecasting
     salud ocupacional (outbox V32) ──POST …/inbox/shift-updated──────►      │
                                                                             │
     monolito ◄──POST /internal/occupational-health/rotation-suggested──────┤ (outbox af_outbox)
     monolito ◄──GET  /internal/{iam,personal-dosimetry,plant-config}/…─────┘ (nombres, jornadas)

Portal ──HTTP──► monolito (todo)  y  ──HTTP──► AI Forecasting (riesgo y analítica)
```

- **Todo lo que cruza la red va por outbox con reintento.** Si el otro lado está caído o dormido, el hecho queda pendiente y se reentrega. Los inbox deduplican por `eventId`.
- **La ingesta confirma el mensaje al broker (PUBACK) solo cuando el monolito lo aceptó.** Además usa una sesión MQTT persistente (`cleanStart=false`). Con el monolito caído las lecturas esperan en el broker, no se pierden. Está verificado en local.
- **Autenticación servicio↔servicio:** JWT HS256 firmado con el mismo `JWT_SECRET`, con `sub=service:<nombre>` y `role=SERVICE`.
  - En el monolito, ese token solo abre `/internal/**`, y `/internal/**` solo admite ese token: ni un ADMIN entra.
  - En AI Forecasting, ese token actúa como administrador del inbox.
- **AI Forecasting valida el JWT del usuario sin llamar a IAM** (firma + caducidad). Para saber a qué organización representa la cuenta pregunta a `GET /internal/iam/users/by-email` y guarda la respuesta 30 s. Una cuenta desactivada deja de entrar como mucho 30 s después.

## Variables de entorno

**Monolito** (además de las de siempre):

| Variable | Para qué |
|---|---|
| `EMSAFE_AI_FORECASTING_URL` | URL de AI Forecasting. En `dev`, por defecto `http://localhost:8090`. Vacía = no desplegado: no se le entrega nada |
| `SPRING_PROFILES_ACTIVE` | `prod,ingestion-remote` con la ingesta aparte. `ingestion` sigue existiendo: es el suscriptor dentro del monolito, el modo antiguo |
| `EMSAFE_MQTT_ENABLED=true` | el monolito sigue conectado al broker para **publicar** la config de los dosímetros y las órdenes del enchufe |

**AI Forecasting:**

| Variable | Para qué |
|---|---|
| `MYSQL_URL` / `MYSQL_USER` / `MYSQL_PASSWORD` | su base (`emsafe_aiforecasting`) |
| `JWT_SECRET` | el **mismo** del monolito |
| `EMSAFE_MONOLITH_URL` | URL del monolito |
| `CORS_ALLOWED_ORIGINS` | el origen del portal |
| `GEMINI_API_KEY`, `EMSAFE_AIFORECASTING_LLM_ENABLED` | la IA (antes estaban en el monolito) |

**Ingesta:**

| Variable | Para qué |
|---|---|
| `JWT_SECRET` | el mismo del monolito (sin él no arranca) |
| `EMSAFE_MONOLITH_URL` | URL del monolito |
| `EMSAFE_MQTT_HOST`, `_PORT`, `_TLS`, `_USERNAME`, `_PASSWORD` | el broker |
| `EMSAFE_MQTT_CLIENT_ID` | por defecto `emsafe-ingestion`. Tiene que ser distinto del del monolito (`emsafe-backend`) |

## En Azure Container Apps

- **La ingesta va con `min-replicas 1` siempre.** No recibe HTTP, y Container Apps solo
  despierta una app por HTTP: con `min 0` se dormiría y no volvería a arrancar.
- El monolito y AI Forecasting pueden quedarse en `min 0`: la ingesta despierta al monolito,
  y el monolito despierta a AI Forecasting, con su primera petición.
- **Una réplica como máximo en el monolito** (STOMP en memoria).

## Diagnóstico

- **Ingesta:** `GET http://localhost:8091/status` da los contadores: recibidos, entregados, en cola, descartados por contrato, rechazados por el monolito, reintentos y último error.
- **AI Forecasting:** `GET /health` y Swagger en `:8090/swagger-ui/index.html`.
- **Hechos pendientes:**
  - `SELECT * FROM occupational_health_outbox WHERE published_at IS NULL` (monolito → AI Forecasting).
  - `SELECT * FROM emsafe_aiforecasting.af_outbox WHERE published_at IS NULL` (AI Forecasting → monolito).
