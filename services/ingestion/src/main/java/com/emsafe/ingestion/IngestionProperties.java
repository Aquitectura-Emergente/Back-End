package com.emsafe.ingestion;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuración del servicio de ingesta.
 *
 * @param monolithUrl         URL base del monolito, sin barra final (p. ej. {@code http://localhost:8080})
 * @param jwtSecret           el mismo {@code JWT_SECRET} del monolito (Base64): firma el token de servicio
 * @param serviceName         sujeto del token de servicio ({@code service:<nombre>})
 * @param queueCapacity       mensajes en espera antes de frenar al cliente MQTT
 * @param maxServerErrorRetries reintentos ante un 5xx del monolito antes de descartar el mensaje
 * @param maxBackoffMs        tope de la espera entre reintentos
 * @param requestTimeoutMs    tiempo máximo de una petición al monolito (cubre su arranque en frío)
 */
@ConfigurationProperties(prefix = "emsafe.ingestion")
public record IngestionProperties(
        String monolithUrl,
        String jwtSecret,
        String serviceName,
        int queueCapacity,
        int maxServerErrorRetries,
        long maxBackoffMs,
        long requestTimeoutMs) {

    public IngestionProperties {
        if (monolithUrl == null || monolithUrl.isBlank()) monolithUrl = "http://localhost:8080";
        monolithUrl = monolithUrl.endsWith("/") ? monolithUrl.substring(0, monolithUrl.length() - 1) : monolithUrl;
        if (serviceName == null || serviceName.isBlank()) serviceName = "ingestion";
        if (queueCapacity <= 0) queueCapacity = 1000;
        if (maxServerErrorRetries <= 0) maxServerErrorRetries = 10;
        if (maxBackoffMs <= 0) maxBackoffMs = 30000;
        if (requestTimeoutMs <= 0) requestTimeoutMs = 90000;
    }
}
