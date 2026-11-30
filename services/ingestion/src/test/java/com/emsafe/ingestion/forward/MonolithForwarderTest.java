package com.emsafe.ingestion.forward;

import com.emsafe.ingestion.forward.MonolithForwarder.Outcome;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class MonolithForwarderTest {

    /** 32 bytes en Base64, como el JWT_SECRET de desarrollo. */
    static final String SECRET = "ZW1zYWZlLXRlc3Qtc2VjcmV0LWtleS0zMi1ieXRlcy1sb25nLW9r";

    private MockRestServiceServer server;
    private MonolithForwarder forwarder;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://monolito");
        server = MockRestServiceServer.bindTo(builder).build();
        forwarder = new MonolithForwarder(builder.build(), new ServiceTokenIssuer(SECRET, "ingestion", Clock.systemUTC()));
    }

    @Test
    @DisplayName("reenvía tópico y payload con un token de servicio válido")
    void forwardsWithServiceToken() {
        server.expect(requestTo("http://monolito" + MonolithForwarder.PATH))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"topic\":\"edge/E1/status\",\"payload\":\"{\\\"status\\\":\\\"ONLINE\\\"}\"}"))
                .andExpect(request -> {
                    String auth = request.getHeaders().getFirst("Authorization");
                    assertThat(auth).startsWith("Bearer ");
                    Claims claims = Jwts.parser()
                            .verifyWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET))).build()
                            .parseSignedClaims(auth.substring(7)).getPayload();
                    assertThat(claims.getSubject()).isEqualTo("service:ingestion");
                    assertThat(claims.get("role", String.class)).isEqualTo("SERVICE");
                })
                .andRespond(withStatus(HttpStatus.ACCEPTED));

        assertThat(forwarder.forward("edge/E1/status", "{\"status\":\"ONLINE\"}".getBytes())).isEqualTo(Outcome.DELIVERED);
        server.verify();
    }

    @Test
    @DisplayName("clasifica las respuestas del monolito")
    void classifiesResponses() {
        assertThat(respond(HttpStatus.SERVICE_UNAVAILABLE)).isEqualTo(Outcome.SERVER_ERROR);
        assertThat(respond(HttpStatus.INTERNAL_SERVER_ERROR)).isEqualTo(Outcome.SERVER_ERROR);
        assertThat(respond(HttpStatus.FORBIDDEN)).isEqualTo(Outcome.SERVER_ERROR);
        assertThat(respond(HttpStatus.TOO_MANY_REQUESTS)).isEqualTo(Outcome.SERVER_ERROR);
        assertThat(respond(HttpStatus.BAD_REQUEST)).isEqualTo(Outcome.REJECTED);
        assertThat(respond(HttpStatus.UNPROCESSABLE_ENTITY)).isEqualTo(Outcome.REJECTED);
    }

    private Outcome respond(HttpStatus status) {
        server.reset();
        server.expect(requestTo("http://monolito" + MonolithForwarder.PATH)).andRespond(withStatus(status));
        return forwarder.forward("iot/X/status", "{}".getBytes());
    }

    @Test
    @DisplayName("sin JWT_SECRET el servicio no arranca")
    void secretIsRequired() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ServiceTokenIssuer("", "ingestion", Clock.systemUTC()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET");
    }
}
