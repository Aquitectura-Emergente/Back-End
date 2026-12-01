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
    @DisplayName("el análisis del periodo se pide sin refresh, con el token de servicio, y se lee el contrato")
    void readsPeriodInsightsWithoutRefresh() {
        server.expect(requestTo(BASE + "/api/v1/ai-forecasting/analytics/organizations/8/insights"
                        + "?from=2026-11-01&to=2026-11-30&zone=America/Lima"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(request -> {
                    String token = request.getHeaders().getFirst("Authorization").substring(7);
                    assertThat(jwt.isServiceToken(token)).isTrue();
                    assertThat(request.getURI().getQuery()).doesNotContain("refresh");
                })
                .andRespond(withSuccess("""
                        {"success":true,"data":{"organizationId":8,"generatedBy":"LLM","model":"gemini-x",
                         "generatedAt":"2026-11-30T20:00:00Z","period":{"from":"2026-11-01","to":"2026-11-30",
                         "zone":"America/Lima"},"isAdvisory":true,"disclaimer":"Aviso","resumen":"Resumen",
                         "hallazgos":[{"texto":"H1","nivel":"CRITICO"}],
                         "recomendaciones":[{"accion":"A1","motivo":"M1","prioridad":"ALTA",
                           "operariosAfectados":[12],"puestosAfectados":[]}],
                         "calidadDatos":"Completa"}}""", org.springframework.http.MediaType.APPLICATION_JSON));

        AiForecastingClient.PeriodInsights insights = client.periodInsights(8L,
                java.time.LocalDate.of(2026, 11, 1), java.time.LocalDate.of(2026, 11, 30), "America/Lima")
                .orElseThrow();

        assertThat(insights.generatedBy()).isEqualTo("LLM");
        assertThat(insights.generatedAt()).isEqualTo(Instant.parse("2026-11-30T20:00:00Z"));
        assertThat(insights.hallazgos()).containsExactly(new AiForecastingClient.Hallazgo("H1", "CRITICO"));
        assertThat(insights.recomendaciones().get(0).operariosAfectados()).containsExactly(12L);
        assertThat(insights.calidadDatos()).isEqualTo("Completa");
        server.verify();
    }

    @Test
    @DisplayName("si el análisis falla, lanza con el estado para que el reporte use la nota de no disponible")
    void insightsFailureThrows() {
        server.expect(requestTo(org.hamcrest.Matchers.startsWith(BASE + "/api/v1/ai-forecasting/analytics")))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertThatThrownBy(() -> client.periodInsights(8L, java.time.LocalDate.of(2026, 11, 1),
                java.time.LocalDate.of(2026, 11, 30), "America/Lima"))
                .isInstanceOfSatisfying(DeliveryException.class, e -> assertThat(e.status()).isEqualTo(502));
    }

    @Test
    @DisplayName("sin URL configurada el cliente está apagado y no hace nada")
    void disabledClientDoesNothing() {
        AiForecastingClient disabled = AiForecastingClient.disabled();
        assertThat(disabled.enabled()).isFalse();
        disabled.exposureWarningRaised(warning());
        assertThat(disabled.periodInsights(8L, java.time.LocalDate.of(2026, 11, 1),
                java.time.LocalDate.of(2026, 11, 30), "America/Lima")).isEmpty();
    }
}
