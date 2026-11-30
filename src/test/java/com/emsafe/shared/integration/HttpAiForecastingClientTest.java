package com.emsafe.shared.integration;

import com.emsafe.iam.infrastructure.security.JwtUtil;
import com.emsafe.shared.integration.AiForecastingClient.DeliveryException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** El cliente del monolito hacia el inbox del microservicio AI Forecasting. */
class HttpAiForecastingClientTest {

    private static final String BASE = "http://ai-forecasting";

    private MockRestServiceServer server;
    private HttpAiForecastingClient client;
    private JwtUtil jwt;

    @BeforeEach
    void setUp() {
        jwt = new JwtUtil();
        ReflectionTestUtils.setField(jwt, "secret", "dGVzdC1zZWNyZXQta2V5LWZvci10ZXN0aW5nLW9ubHktbmVlZHMtMzItYnl0ZXM=");
        ReflectionTestUtils.setField(jwt, "expirationMs", 3_600_000L);
        // Como el RestClient.Builder de Spring Boot: el ObjectMapper del proyecto (fechas ISO).
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper()
                .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
                .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE).messageConverters(c -> {
            c.removeIf(m -> m instanceof org.springframework.http.converter.json.MappingJackson2HttpMessageConverter);
            c.add(new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(mapper));
        });
        server = MockRestServiceServer.bindTo(builder).build();
        client = new HttpAiForecastingClient(builder.build(), jwt);
    }

    private static AiForecastingClient.ExposureWarningRaised warning() {
        return new AiForecastingClient.ExposureWarningRaised("ev-1", "ev-1", 8L, "S-1", 101L,
                new BigDecimal("7200"), new BigDecimal("12000"), 7L, Instant.parse("2026-11-10T12:00:00Z"),
                "MAGNETIC_TIME_INDEX_V1", "uT*s");
    }

    @Test
    @DisplayName("entrega al inbox con un token de servicio del monolito y el cuerpo del contrato")
    void postsToTheInboxWithAServiceToken() {
        server.expect(requestTo(BASE + AiForecastingClient.WARNING_PATH))
                .andExpect(method(HttpMethod.POST))
                .andExpect(request -> {
                    String token = request.getHeaders().getFirst("Authorization").substring(7);
                    assertThat(jwt.isTokenValid(token)).isTrue();
                    assertThat(jwt.isServiceToken(token)).isTrue();
                    assertThat(jwt.extractEmail(token)).isEqualTo("service:emsafe-backend");
                })
                .andExpect(headerDoesNotExist(HttpAiForecastingClient.REDACTION_HEADER))
                .andExpect(content().json("""
                        {"eventId":"ev-1","correlationId":"ev-1","organizationId":8,"sessionId":"S-1",
                         "workerId":101,"accumulatedIndex":7200,"limitIndex":12000,"limitVersionId":7,
                         "capturedAt":"2026-11-10T12:00:00Z","methodId":"MAGNETIC_TIME_INDEX_V1","unit":"uT*s"}"""))
                .andRespond(withSuccess());

        client.exposureWarningRaised(warning());
        server.verify();
    }

    @Test
    @DisplayName("dentro del ámbito de la semilla pide la redacción por plantilla")
    void templateScopeTravelsAsAHeader() {
        server.expect(requestTo(BASE + AiForecastingClient.WARNING_PATH))
                .andExpect(header(HttpAiForecastingClient.REDACTION_HEADER, "template"))
                .andRespond(withSuccess());

        AiForecastingRedactionScope.templateOnly(() -> client.exposureWarningRaised(warning()));
        server.verify();
        assertThat(AiForecastingRedactionScope.isTemplateOnly()).isFalse();
    }

    @Test
    @DisplayName("cualquier respuesta que no sea 2xx lanza, con el estado, para que el relay reintente")
    void nonSuccessThrowsWithTheStatus() {
        server.expect(requestTo(BASE + AiForecastingClient.WARNING_PATH)).andRespond(withStatus(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> client.exposureWarningRaised(warning()))
                .isInstanceOfSatisfying(DeliveryException.class, e -> {
                    assertThat(e.status()).isEqualTo(409);
                    assertThat(e.isConflict()).isTrue();
                    assertThat(e.isPermanent()).isFalse();
                });

        server.reset();
        server.expect(requestTo(BASE + AiForecastingClient.WARNING_PATH))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> client.exposureWarningRaised(warning()))
                .isInstanceOfSatisfying(DeliveryException.class, e -> assertThat(e.isPermanent()).isFalse());

        server.reset();
        server.expect(requestTo(BASE + AiForecastingClient.WARNING_PATH)).andRespond(withStatus(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> client.exposureWarningRaised(warning()))
                .isInstanceOfSatisfying(DeliveryException.class, e -> assertThat(e.isPermanent()).isTrue());
    }

    @Test
    @DisplayName("sin URL configurada el cliente está apagado y no hace nada")
    void disabledClientDoesNothing() {
        AiForecastingClient disabled = AiForecastingClient.disabled();
        assertThat(disabled.enabled()).isFalse();
        disabled.exposureWarningRaised(warning());
    }
}
