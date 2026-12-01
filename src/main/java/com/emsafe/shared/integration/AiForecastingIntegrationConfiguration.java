package com.emsafe.shared.integration;

import com.emsafe.iam.infrastructure.security.JwtUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Dónde está AI Forecasting: {@code emsafe.ai-forecasting.url} ({@code EMSAFE_AI_FORECASTING_URL}).
 *
 * <p>Vacía = el servicio no está desplegado. Entonces {@link AiForecastingClient#disabled()} no entrega nada y los
 * relays dan por despachados los hechos que solo eran para él: así el monolito funciona igual sin
 * él (lo que pasa en los tests) en vez de acumular una cola que nadie drenará.</p>
 */
@Configuration
public class AiForecastingIntegrationConfiguration {

    private static final Logger log = LoggerFactory.getLogger(AiForecastingIntegrationConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    AiForecastingClient aiForecastingClient(@Value("${emsafe.ai-forecasting.url:}") String url, JwtUtil jwt,
                                            RestClient.Builder restClients,
                                            @Value("${emsafe.ai-forecasting.insights-timeout-ms:45000}")
                                            int insightsTimeoutMs) {
        if (url == null || url.isBlank()) {
            log.info("AI Forecasting: no URL configured (emsafe.ai-forecasting.url); its events are not delivered");
            return AiForecastingClient.disabled();
        }
        String base = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10_000);
        // Largo a propósito: si el servicio escaló a cero, la primera petición lo despierta.
        factory.setReadTimeout(90_000);
        // El análisis del periodo para el anexo del reporte: hay un SSO esperando. AI Forecasting corta
        // a Gemini a los 30 s y responde con reglas, así que 45 s le dan margen sin dejar colgado el
        // reporte; si se agota, el reporte sale con la nota de "no disponible".
        SimpleClientHttpRequestFactory insightsFactory = new SimpleClientHttpRequestFactory();
        insightsFactory.setConnectTimeout(5_000);
        insightsFactory.setReadTimeout(insightsTimeoutMs);
        log.info("AI Forecasting: delivering events to {}", base);
        // El builder de Spring Boot trae el ObjectMapper del proyecto: fechas ISO-8601, no números.
        // clone(): baseUrl y requestFactory modifican el builder, que es un prototipo compartido.
        return new HttpAiForecastingClient(
                restClients.clone().baseUrl(base).requestFactory(factory).build(),
                restClients.clone().baseUrl(base).requestFactory(insightsFactory).build(), jwt);
    }
}
