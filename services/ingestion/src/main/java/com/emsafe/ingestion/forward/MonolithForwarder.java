package com.emsafe.ingestion.forward;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Entrega un mensaje ya validado al monolito:
 * {@code POST /internal/device-management/mqtt-messages}.
 *
 * <p>Clasifica la respuesta para que quien llama decida si reintenta:</p>
 * <ul>
 *   <li><b>2xx</b> → {@link Outcome#DELIVERED}.</li>
 *   <li><b>Sin respuesta</b> (monolito caído o despertando) → {@link Outcome#UNAVAILABLE}: se
 *       reintenta sin límite, porque el mensaje es bueno y el fallo es nuestro.</li>
 *   <li><b>5xx</b>, <b>401/403</b>, <b>408</b>, <b>429</b> → {@link Outcome#SERVER_ERROR}: se
 *       reintenta con tope, para que un mensaje que siempre revienta no bloquee la cola.</li>
 *   <li><b>Otro 4xx</b> → {@link Outcome#REJECTED}: el monolito no lo quiere; reintentar no
 *       cambiaría nada.</li>
 * </ul>
 */
public class MonolithForwarder {

    public static final String PATH = "/internal/device-management/mqtt-messages";
    private static final Logger log = LoggerFactory.getLogger(MonolithForwarder.class);

    public enum Outcome { DELIVERED, REJECTED, SERVER_ERROR, UNAVAILABLE }

    private final RestClient http;
    private final ServiceTokenIssuer tokens;

    public MonolithForwarder(RestClient http, ServiceTokenIssuer tokens) {
        this.http = http;
        this.tokens = tokens;
    }

    public Outcome forward(String topic, byte[] payload) {
        try {
            http.post()
                    .uri(PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + tokens.token())
                    .body(Map.of("topic", topic, "payload", new String(payload, StandardCharsets.UTF_8)))
                    .retrieve()
                    .toBodilessEntity();
            return Outcome.DELIVERED;
        } catch (RestClientResponseException e) {
            return classify(e.getStatusCode(), topic, e.getResponseBodyAsString());
        } catch (ResourceAccessException e) {
            log.debug("Monolith unreachable while forwarding {}: {}", topic, e.getMessage());
            return Outcome.UNAVAILABLE;
        }
    }

    static Outcome classify(HttpStatusCode status, String topic, String body) {
        int code = status.value();
        if (status.is5xxServerError() || code == 401 || code == 403 || code == 408 || code == 429) {
            log.warn("Monolith answered {} for {}: {}", code, topic, abbreviate(body));
            return Outcome.SERVER_ERROR;
        }
        log.warn("Monolith rejected the message on {} ({}): {}", topic, code, abbreviate(body));
        return Outcome.REJECTED;
    }

    private static String abbreviate(String body) {
        if (body == null) return "";
        return body.length() > 300 ? body.substring(0, 300) + "…" : body;
    }
}
