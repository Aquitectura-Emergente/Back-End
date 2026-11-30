package com.emsafe.shared.integration;

import com.emsafe.iam.infrastructure.security.JwtUtil;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * {@link AiForecastingClient} por HTTP, con el token de servicio del monolito
 * ({@code sub=service:emsafe-backend}, {@code role=SERVICE}). El servicio lo trata como
 * administrador en su inbox, igual que antes el relay en proceso.
 */
public class HttpAiForecastingClient implements AiForecastingClient {

    static final String REDACTION_HEADER = "X-Emsafe-Redaction";
    private static final long TOKEN_LIFETIME_MS = 3_600_000;
    private static final long RENEW_BEFORE_MS = 60_000;

    private final RestClient http;
    private final JwtUtil jwt;
    private String token;
    private long tokenExpiresAt;

    public HttpAiForecastingClient(RestClient http, JwtUtil jwt) {
        this.http = http;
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
