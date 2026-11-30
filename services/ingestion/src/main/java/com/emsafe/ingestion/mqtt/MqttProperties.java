package com.emsafe.ingestion.mqtt;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * {@code emsafe.mqtt.*}: las mismas variables que usaba el monolito
 * ({@code EMSAFE_MQTT_HOST}, {@code _PORT}, {@code _TLS}, {@code _USERNAME}, {@code _PASSWORD}).
 *
 * @param cleanStart           {@code false} (por defecto): sesión persistente. Si el servicio se
 *                             reinicia, el broker guarda lo publicado mientras tanto y lo reentrega.
 *                             El monolito usaba {@code true} y lo perdía.
 * @param sessionExpirySeconds cuánto guarda el broker la sesión sin conexión
 * @param retainedSyncMs       cuánto dura la suscripción no compartida que lee los retained al conectar
 */
@ConfigurationProperties(prefix = "emsafe.mqtt")
public record MqttProperties(
        String host,
        int port,
        boolean tls,
        String username,
        String password,
        String clientId,
        boolean cleanStart,
        long sessionExpirySeconds,
        long maxReconnectDelayMs,
        long retainedSyncMs) {

    /** Cada mensaje lo procesa una sola réplica de ingesta (mismo grupo que usaba el monolito). */
    public static final List<String> SHARED_SUBSCRIPTIONS = List.of(
            "$share/ingestion/iot/+/telemetry",
            "$share/ingestion/iot/+/status",
            "$share/ingestion/edge/+/status",
            "$share/ingestion/iot/+/state");
    /** Las suscripciones compartidas no reciben retained: se leen un momento al conectar. */
    public static final List<String> RETAINED_SYNC_SUBSCRIPTIONS = List.of(
            "iot/+/status", "edge/+/status", "iot/+/state");
    public static final int QOS = 1;

    public MqttProperties {
        if (host == null || host.isBlank()) host = "localhost";
        if (port <= 0) port = 1883;
        if (clientId == null || clientId.isBlank()) clientId = "emsafe-ingestion";
        if (sessionExpirySeconds <= 0) sessionExpirySeconds = 3600;
        if (maxReconnectDelayMs <= 0) maxReconnectDelayMs = 30000;
        if (retainedSyncMs <= 0) retainedSyncMs = 5000;
    }

    public String serverUri() {
        return (tls ? "ssl://" : "tcp://") + host + ":" + port;
    }
}
