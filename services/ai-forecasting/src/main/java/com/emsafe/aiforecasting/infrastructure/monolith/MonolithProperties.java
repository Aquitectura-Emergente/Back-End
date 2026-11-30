package com.emsafe.aiforecasting.infrastructure.monolith;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Dónde está el monolito EMSafe y cómo hablarle.
 *
 * @param url       URL base, sin barra final ({@code http://localhost:8080})
 * @param timeoutMs tiempo máximo de una petición; largo porque el monolito puede estar despertando
 */
@ConfigurationProperties(prefix = "emsafe.monolith")
public record MonolithProperties(String url, long timeoutMs) {

    public MonolithProperties {
        if (url == null || url.isBlank()) url = "http://localhost:8080";
        url = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        if (timeoutMs <= 0) timeoutMs = 60000;
    }
}
