package com.emsafe.aiforecasting.infrastructure.monolith;

import com.emsafe.aiforecasting.TestActors;
import com.emsafe.aiforecasting.application.ForecastingActor;
import com.emsafe.aiforecasting.domain.model.ClosedExposureSession;
import com.emsafe.aiforecasting.infrastructure.monolith.OccupationalHealthGateway.Envelope;
import com.emsafe.aiforecasting.infrastructure.monolith.OccupationalHealthGateway.RotationSuggestedMessage;
import com.emsafe.aiforecasting.infrastructure.security.ServiceJwt;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Los adaptadores hacia {@code /internal/**} del monolito: qué piden, cómo traducen la respuesta y
 * qué hacen cuando el monolito falla. Sustituyen a {@code AnalyticsAdaptersTest},
 * {@code IamForecastingActorDirectoryTest} e {@code IamWorkerNameAdapterTest}, que probaban los
 * mismos adaptadores cuando eran llamadas en proceso.
 */
class MonolithAdaptersTest {

    private static final String BASE = "http://monolito";
    private static final Instant FROM = Instant.parse("2026-11-01T05:00:00Z");
    private static final Instant TO = Instant.parse("2026-11-29T05:00:00Z");
    private static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");

    private MockRestServiceServer server;
    private MonolithClient client;
    private Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @BeforeEach
    void setUp() {
        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE)
                .messageConverters(c -> {
                    c.removeIf(m -> m instanceof MappingJackson2HttpMessageConverter);
                    c.add(new MappingJackson2HttpMessageConverter(json));
                });
        server = MockRestServiceServer.bindTo(builder).build();
        client = new MonolithClient(builder.build(), new ServiceJwt(TestActors.SECRET, "ai-forecasting", clock));
    }

    private static String json(String body) {
        return body;
    }

    // ─── Jornadas (Personal Dosimetry) ──────────────────────────────────────

    @Test
    @DisplayName("el historial se pide con el rango ISO y se traduce al dominio, descartando otra unidad o método")
    void closedSessionsAreMappedAndFiltered() {
        server.expect(requestTo(BASE + "/internal/personal-dosimetry/organizations/8/closed-sessions"
                        + "?from=2026-11-01T05:00:00Z&to=2026-11-29T05:00:00Z"))
                .andExpect(header("Authorization", org.hamcrest.Matchers.startsWith("Bearer ")))
                .andRespond(withSuccess(json("""
                        [{"sessionId":"S-1","workerId":101,"jobPositionId":10,"accumulatedIndex":9700.5,
                          "limitIndex":12000,"warningRatio":0.8,"warningRaised":true,"limitExceeded":false,
                          "startedAt":"2026-11-10T13:00:00Z","endedAt":"2026-11-10T21:00:00Z",
                          "finalizedAt":"2026-11-10T21:01:00Z","coveragePercentage":98.5,
                          "coverageComplete":false,"unit":"uT*s","methodId":"MAGNETIC_TIME_INDEX_V1"},
                         {"sessionId":"S-unit","workerId":101,"jobPositionId":10,"accumulatedIndex":1,
                          "limitIndex":12000,"warningRaised":false,"limitExceeded":false,
                          "startedAt":"2026-11-10T13:00:00Z","endedAt":"2026-11-10T21:00:00Z",
                          "coverageComplete":true,"unit":"mT*s","methodId":"MAGNETIC_TIME_INDEX_V1"},
                         {"sessionId":"S-method","workerId":101,"jobPositionId":10,"accumulatedIndex":1,
                          "limitIndex":12000,"warningRaised":false,"limitExceeded":false,
                          "startedAt":"2026-11-10T13:00:00Z","endedAt":"2026-11-10T21:00:00Z",
                          "coverageComplete":true,"unit":"uT*s","methodId":"OTHER"}]"""), MediaType.APPLICATION_JSON));

        List<ClosedExposureSession> sessions = new MonolithCatalogAdapters.ClosedSessions(client).closedSessions(8L, FROM, TO);

        Instant end = Instant.parse("2026-11-10T21:00:00Z");
        assertThat(sessions).containsExactly(new ClosedExposureSession("S-1", 101L, 10L, new BigDecimal("9700.5"),
                new BigDecimal("12000"), true, false, end.minusSeconds(8 * 3600), end, false));
        server.verify();
    }

    @Test
    @DisplayName("un rango vacío no llama al monolito")
    void emptyRangeDoesNotCallTheMonolith() {
        assertThat(new MonolithCatalogAdapters.ClosedSessions(client).closedSessions(8L, TO, FROM)).isEmpty();
        assertThat(new MonolithCatalogAdapters.ClosedSessions(client).closedSessions(null, FROM, TO)).isEmpty();
        server.verify();
    }

    @Test
    @DisplayName("si el monolito falla al dar el historial, el error se propaga: un vacío daría cifras falsas")
    void historyFailureIsNotHidden() {
        server.expect(requestTo(org.hamcrest.Matchers.startsWith(BASE + "/internal/personal-dosimetry")))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> new MonolithCatalogAdapters.ClosedSessions(client).closedSessions(8L, FROM, TO))
                .isInstanceOf(HttpServerErrorException.class);
    }

    @Test
    @DisplayName("jornada abierta: el id si la hay, vacío si no")
    void openSession() {
        server.expect(requestTo(BASE + "/internal/personal-dosimetry/organizations/8/workers/101/open-session"))
                .andRespond(withSuccess("{\"sessionId\":\"S-9\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/internal/personal-dosimetry/organizations/8/workers/102/open-session"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        MonolithCatalogAdapters.OpenSessions open = new MonolithCatalogAdapters.OpenSessions(client);
        assertThat(open.openSessionId(8L, 101L)).contains("S-9");
        assertThat(open.openSessionId(8L, 102L)).isEmpty();
        server.verify();
    }

    // ─── Nombres (IAM, Plant Configuration) ─────────────────────────────────

    @Test
    @DisplayName("nombres de puesto por id; un fallo deja la analítica sin nombres en vez de romperla")
    void positionNames() {
        server.expect(requestTo(BASE + "/internal/plant-config/organizations/8/position-names"))
                .andRespond(withSuccess("{\"10\":\"Prensa\",\"20\":\"Soldadura\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/internal/plant-config/organizations/8/position-names"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        MonolithCatalogAdapters.PositionNames catalog = new MonolithCatalogAdapters.PositionNames(client);
        assertThat(catalog.positionNames(8L)).containsOnly(entry(10L, "Prensa"), entry(20L, "Soldadura"));
        assertThat(catalog.positionNames(8L)).isEmpty();
    }

    @Test
    @DisplayName("nombres de operarios: se piden los ids; sin ids u organización no se llama")
    void workerNames() {
        server.expect(requestTo(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.startsWith(BASE + "/internal/iam/organizations/8/worker-names?ids="),
                        org.hamcrest.Matchers.containsString("12"))))
                .andRespond(withSuccess("{\"12\":\"Carlos Rojas\"}", MediaType.APPLICATION_JSON));

        MonolithCatalogAdapters.WorkerNames names = new MonolithCatalogAdapters.WorkerNames(client);
        assertThat(names.namesOf(8L, Set.of(12L))).isEqualTo(Map.of(12L, "Carlos Rojas"));
        assertThat(names.namesOf(8L, Set.of())).isEmpty();
        assertThat(names.namesOf(null, Set.of(12L))).isEmpty();
        server.verify();
    }

    // ─── Actores (IAM) ──────────────────────────────────────────────────────

    @Test
    @DisplayName("a qué organización representa cada cuenta (la misma regla que IamForecastingActorDirectory)")
    void actorMapping() {
        assertThat(MonolithForecastingActorDirectory.toActor(user(1, "ADMIN", null, null)))
                .isEqualTo(new ForecastingActor(1L, true, null));
        assertThat(MonolithForecastingActorDirectory.toActor(user(8, "CLIENT", "Company", null)))
                .isEqualTo(new ForecastingActor(8L, false, 8L));
        assertThat(MonolithForecastingActorDirectory.toActor(user(9, "CLIENT", "individual", null)).organizationId())
                .isNull();
        assertThat(MonolithForecastingActorDirectory.toActor(user(30, "SSO_RESPONSIBLE", null, 8L)))
                .isEqualTo(new ForecastingActor(30L, false, 8L));
        assertThat(MonolithForecastingActorDirectory.toActor(user(31, "SSO_RESPONSIBLE", null, null)).organizationId())
                .isNull();
        assertThat(MonolithForecastingActorDirectory.toActor(user(40, "WORKER", null, 8L)).organizationId()).isNull();
        assertThat(MonolithForecastingActorDirectory.toActor(user(50, "TECHNICIAN", null, null)).organizationId())
                .isNull();
    }

    @Test
    @DisplayName("cuenta desactivada o inexistente = desconocida, y la respuesta se guarda un rato")
    void actorLookupHonoursEnabledAndCaches() {
        server.expect(ExpectedCount.once(), requestTo(BASE + "/internal/iam/users/by-email?email=sso@x.test"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":30,\"role\":\"SSO_RESPONSIBLE\",\"organizationId\":8,\"enabled\":true}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/internal/iam/users/by-email?email=off@x.test"))
                .andRespond(withSuccess("{\"id\":31,\"role\":\"SSO_RESPONSIBLE\",\"organizationId\":8,\"enabled\":false}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/internal/iam/users/by-email?email=ghost@x.test"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        MonolithForecastingActorDirectory directory = new MonolithForecastingActorDirectory(client, clock);
        assertThat(directory.findByUsername("sso@x.test")).contains(new ForecastingActor(30L, false, 8L));
        // Segunda vez, de la caché: el servidor solo esperaba una llamada.
        assertThat(directory.findByUsername("sso@x.test")).contains(new ForecastingActor(30L, false, 8L));
        assertThat(directory.findByUsername("off@x.test")).isEmpty();
        assertThat(directory.findByUsername("ghost@x.test")).isEmpty();
        server.verify();
    }

    // ─── Occupational Health ────────────────────────────────────────────────

    @Test
    @DisplayName("RotationSuggested viaja con su sobre entero, para que el inbox deduplique el reintento")
    void rotationSuggestedCarriesTheEnvelope() {
        server.expect(requestTo(BASE + OccupationalHealthGateway.ROTATION_SUGGESTED_PATH))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {"envelope":{"eventId":"ev-1","schemaVersion":1,"organizationId":8,
                                     "occurredAt":"2026-11-29T11:59:00","correlationId":"corr-1","causationId":"cause-1"},
                         "suggestionId":"a-1","workerId":101,"candidateWorkerIds":[200],
                         "criticality":"HIGH","rationale":"r","sessionId":"S-1"}"""))
                .andRespond(withStatus(HttpStatus.ACCEPTED));

        new OccupationalHealthGateway.Http(client).rotationSuggested(new RotationSuggestedMessage(
                new Envelope("ev-1", 1, 8L, LocalDateTime.parse("2026-11-29T11:59:00"), "corr-1", "cause-1"),
                "a-1", 101L, List.of(200L), null, "HIGH", "r", "S-1"));
        server.verify();
    }

    private static MonolithForecastingActorDirectory.UserSummary user(long id, String role, String clientType,
                                                                      Long organizationId) {
        return new MonolithForecastingActorDirectory.UserSummary(id, role, clientType, organizationId, true);
    }
}
