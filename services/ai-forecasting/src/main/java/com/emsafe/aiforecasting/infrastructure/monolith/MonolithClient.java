package com.emsafe.aiforecasting.infrastructure.monolith;

import com.emsafe.aiforecasting.infrastructure.security.ServiceJwt;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriBuilder;

import java.net.URI;
import java.util.Optional;
import java.util.function.Function;

/**
 * Cliente HTTP hacia {@code /internal/**} del monolito, siempre con el token de servicio.
 *
 * <p>Los errores se propagan como {@link org.springframework.web.client.RestClientException}: cada
 * adaptador decide si un fallo del monolito es fatal (el inbox, que el relay reintentará) o se
 * degrada (los nombres de la analítica).</p>
 */
public class MonolithClient {

    private final RestClient http;
    private final ServiceJwt jwt;

    public MonolithClient(RestClient http, ServiceJwt jwt) {
        this.http = http;
        this.jwt = jwt;
    }

    public <T> T get(Function<UriBuilder, URI> uri, ParameterizedTypeReference<T> type) {
        return http.get().uri(uri).header("Authorization", bearer()).accept(MediaType.APPLICATION_JSON)
                .retrieve().body(type);
    }

    /** GET que trata el 404 como «no existe». */
    public <T> Optional<T> find(Function<UriBuilder, URI> uri, Class<T> type) {
        try {
            return Optional.ofNullable(http.get().uri(uri).header("Authorization", bearer())
                    .accept(MediaType.APPLICATION_JSON).retrieve().body(type));
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode() == HttpStatus.NOT_FOUND) return Optional.empty();
            throw e;
        }
    }

    public void post(String path, Object body) {
        http.post().uri(path).header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
                .body(body).retrieve().toBodilessEntity();
    }

    private String bearer() {
        return "Bearer " + jwt.serviceToken();
    }
}
