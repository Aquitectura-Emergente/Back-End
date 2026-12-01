package com.emsafe.shared.integration;

import com.emsafe.iam.infrastructure.security.JwtUtil;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * {@link AiForecastingClient} por HTTP, con el token de servicio del monolito
 * ({@code sub=service:emsafe-backend}, {@code role=SERVICE}). El servicio lo trata como
 * administrador en su inbox, igual que antes el relay en proceso, y puede leer la analítica de
 * cualquier organización (el anexo del reporte de cumplimiento).
 */
public class HttpAiForecastingClient implements AiForecastingClient {

    static final String REDACTION_HEADER = "X-Emsafe-Redaction";
    private static final long TOKEN_LIFETIME_MS = 3_600_000;
    private static final long RENEW_BEFORE_MS = 60_000;

    private final RestClient http;
    /** Para el análisis del periodo: con un timeout más corto, porque hay un SSO esperando el reporte. */
    private final RestClient insightsHttp;
    private final JwtUtil jwt;
    private String token;
    private long tokenExpiresAt;

    public HttpAiForecastingClient(RestClient http, JwtUtil jwt) {
        this(http, http, jwt);
    }

    public HttpAiForecastingClient(RestClient http, RestClient insightsHttp, JwtUtil jwt) {
        this.http = http;
        this.insightsHttp = insightsHttp;
        this.jwt = jwt;
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public void exposureSnapshot(ExposureSnapshot body) {
        post(SNAPSHOT_PATH, body);
    }

    @Override
    public void exposureWarningRaised(ExposureWarningRaised body) {
        post(WARNING_PATH, body);
    }

    @Override
    public void shiftUpdated(ShiftUpdated body) {
        post(SHIFT_UPDATED_PATH, body);
    }

    /** El cuerpo de las respuestas de AI Forecasting: {@code {"success":…, "data":…}}. */
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    record Envelope<T>(boolean success, T data) {
    }

    @Override
    public java.util.Optional<PeriodInsights> periodInsights(Long organizationId, java.time.LocalDate from,
                                                            java.time.LocalDate to, String zone) {
        try {
            Envelope<PeriodInsights> body = insightsHttp.post()
                    .uri(uri -> uri.path(INSIGHTS_PATH)
                            .queryParam("from", from)
                            .queryParam("to", to)
                            .queryParam("zone", zone)
                            .build(organizationId))
                    .header("Authorization", "Bearer " + serviceToken())
                    .retrieve()
                    .body(new ParameterizedTypeReference<Envelope<PeriodInsights>>() { });
            if (body == null || body.data() == null) {
                throw new DeliveryException(200, "AI Forecasting answered without insights", null);
            }
            return java.util.Optional.of(body.data());
        } catch (RestClientResponseException e) {
            throw new DeliveryException(e.getStatusCode().value(),
                    "AI Forecasting answered " + e.getStatusCode().value() + " on insights: "
                            + abbreviate(e.getResponseBodyAsString()), e);
        } catch (ResourceAccessException e) {
            throw new DeliveryException(0, "AI Forecasting unreachable on insights: " + e.getMessage(), e);
        }
    }

    private void post(String path, Object body) {
        try {
            RestClient.RequestBodySpec request = http.post().uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + serviceToken());
            if (AiForecastingRedactionScope.isTemplateOnly()) {
                request = request.header(REDACTION_HEADER, "template");
            }
            request.body(body).retrieve().toBodilessEntity();
        } catch (RestClientResponseException e) {
            throw new DeliveryException(e.getStatusCode().value(),
                    "AI Forecasting answered " + e.getStatusCode().value() + " on " + path + ": "
                            + abbreviate(e.getResponseBodyAsString()), e);
        } catch (ResourceAccessException e) {
            throw new DeliveryException(0, "AI Forecasting unreachable on " + path + ": " + e.getMessage(), e);
        }
    }

    private synchronized String serviceToken() {
        long now = System.currentTimeMillis();
        if (token == null || now > tokenExpiresAt - RENEW_BEFORE_MS) {
            token = jwt.generateServiceToken("emsafe-backend", TOKEN_LIFETIME_MS);
            tokenExpiresAt = now + TOKEN_LIFETIME_MS;
        }
        return token;
    }

    private static String abbreviate(String body) {
        if (body == null) return "";
        return body.length() > 300 ? body.substring(0, 300) + "…" : body;
    }
}
