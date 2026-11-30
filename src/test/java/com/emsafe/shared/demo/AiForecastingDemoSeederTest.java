package com.emsafe.shared.demo;

import com.emsafe.alerts.application.AlarmService;
import com.emsafe.alerts.interfaces.rest.dto.AlertDto;
import com.emsafe.iam.domain.model.AppUser;
import com.emsafe.iam.domain.model.Role;
import com.emsafe.iam.infrastructure.persistence.UserRepository;
import com.emsafe.occupationalhealth.infrastructure.AlertEscalationJob;
import com.emsafe.personaldosimetry.application.ExposureQueryFacade;
import com.emsafe.personaldosimetry.application.ExposureQueryFacade.ClosedSession;
import com.emsafe.personaldosimetry.infrastructure.DosimetryOutboxRelay;
import com.emsafe.plantconfiguration.application.JobPositionService;
import com.emsafe.shared.integration.AiForecastingClient;
import com.emsafe.shared.integration.AiForecastingRedactionScope;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * La semilla de demo de punta a punta, con seed-demo=true: corre al arrancar sobre los datos de
 * DataInitializer y pasa por los servicios de IAM, Plant Configuration, Device Management y Personal
 * Dosimetry. Después el relay de Personal Dosimetry alimenta a AI Forecasting como en producción.
 *
 * <p>Desde que AI Forecasting es un microservicio (2026-11-29) aquí se prueba lo que pasa en el
 * monolito, y lo que se le <b>entrega</b> a AI Forecasting se registra con un doble del cliente HTTP.
 * Lo que AI Forecasting hace con ello (la analítica de las 60 jornadas, las evaluaciones cerradas con
 * SESSION_ENDED) se prueba en el servicio y se verifica de punta a punta en local.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:af_demo_seed;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.flyway.enabled=false",
        "emsafe.ai-forecasting.seed-demo=true",
        // el perfil test apaga el relay; aquí se enciende y se drena a mano (planificador a 1 h)
        "emsafe.personal-dosimetry.outbox-relay-enabled=true",
        "emsafe.personal-dosimetry.outbox-relay-delay-ms=3600000"
})
class AiForecastingDemoSeederTest {

    /** Lo que llegó al inbox de AI Forecasting, y si se pidió con redacción por plantilla. */
    record Delivered(String kind, String sessionId, boolean templateOnly) {
    }

    static final List<Delivered> DELIVERED = new CopyOnWriteArrayList<>();

    /** Doble del cliente HTTP, registrado desde el arranque: la semilla corre en ApplicationReadyEvent. */
    @TestConfiguration
    static class RecordingAiForecasting {
        @Bean
        @Primary
        AiForecastingClient recordingAiForecastingClient() {
            return new AiForecastingClient() {
                @Override
                public boolean enabled() {
                    return true;
                }

                @Override
                public void exposureSnapshot(ExposureSnapshot body) {
                    DELIVERED.add(new Delivered("snapshot", body.sessionId(),
                            AiForecastingRedactionScope.isTemplateOnly()));
                }

                @Override
                public void exposureWarningRaised(ExposureWarningRaised body) {
                    DELIVERED.add(new Delivered("warning", body.sessionId(),
                            AiForecastingRedactionScope.isTemplateOnly()));
                }

                @Override
                public void shiftUpdated(ShiftUpdated body) {
                }
            };
        }
    }

    @Autowired private AiForecastingDemoSeeder seeder;
    @Autowired private UserRepository users;
    @Autowired private ExposureQueryFacade exposures;
    @Autowired private JobPositionService positions;
    @Autowired private DosimetryOutboxRelay relay;
    @Autowired private AlarmService alarms;
    @Autowired private AlertEscalationJob escalation;
    @Autowired private MockMvc mvc;

    private static final String PD = "/api/v1/personal-dosimetry";

    private String ssoToken() throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + DemoExposurePlan.SSO_EMAIL + "\",\"password\":\"sso12345\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.data.token");
    }

    private static MockHttpServletRequestBuilder as(String token, MockHttpServletRequestBuilder request) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private long org() {
        return users.findByEmail(DemoExposurePlan.COMPANY_EMAIL).orElseThrow().getId();
    }

    private List<Long> demoWorkerIds() {
        return DemoExposurePlan.WORKERS.stream()
                .map(w -> users.findByEmail(w.email()).orElseThrow().getId()).toList();
    }

    private List<ClosedSession> demoHistory() {
        Instant now = Instant.now();
        Set<Long> ids = Set.copyOf(demoWorkerIds());
        return exposures.closedSessions(org(), DemoExposurePlan.historyStart(now), now.plusSeconds(1)).stream()
                .filter(s -> ids.contains(s.workerId())).toList();
    }

    private void drainRelay() {
        for (int pass = 0; pass < 20 && relay.drainOnce() > 0; pass++) {
            // sigue hasta que no quede nada entregable
        }
    }

    @Test
    void seedsWorkersHistoryAndOpenSessionsThroughThePublicServicesAndIsIdempotent() {
        long org = org();

        // IAM: 4 WORKER activos de Quantum (operario1 venía de DataInitializer)
        assertThat(DemoExposurePlan.WORKERS).allSatisfy(w -> {
            AppUser u = users.findByEmail(w.email()).orElseThrow();
            assertThat(u.getRole()).isEqualTo(Role.WORKER);
            assertThat(u.getOrganizationId()).isEqualTo(org);
            assertThat(u.isActive()).isTrue();
        });

        // Plant Configuration: los 3 puestos de la demo
        assertThat(positions.listFor(org, null)).extracting(p -> p.name())
                .containsAll(DemoExposurePlan.POSITIONS);

        // Personal Dosimetry: 60 jornadas cerradas, una excedida, una incompleta; una abierta por operario
        List<ClosedSession> history = demoHistory();
        assertThat(history).hasSize(60);
        assertThat(history.stream().filter(ClosedSession::limitExceeded)).hasSize(1);
        assertThat(history.stream().filter(ClosedSession::warningRaised)).hasSize(9);
        assertThat(history.stream().filter(s -> !s.coverageComplete())).hasSize(1);
        assertThat(demoWorkerIds()).allSatisfy(id -> assertThat(exposures.currentExposure(org, id)).isPresent());

        // segunda pasada (otro arranque): nada nuevo
        AiForecastingDemoSeeder.SeedReport again = seeder.seed();
        assertThat(again.workers()).isEqualTo(4);
        assertThat(again.closedSessions()).isZero();
        assertThat(again.openSessions()).isZero();
        assertThat(again.staleSessionsClosed()).isZero();
        assertThat(again.historicalAlertsSettled()).isZero();
        assertThat(demoHistory()).hasSize(60);
    }

    /**
     * El historial llega a AI Forecasting con la redacción por plantilla (cabecera
     * {@code X-Emsafe-Redaction: template}), para no gastar una llamada a Gemini por cada jornada
     * pasada; los avisos de las jornadas abiertas hoy, que entrega el relay después, no.
     */
    @Test
    void theHistoryReachesAiForecastingWithTemplateRedactionAndTodaysWarningsDoNot() {
        drainRelay();
        Set<String> history = demoHistory().stream().map(ClosedSession::sessionId).collect(Collectors.toSet());
        assertThat(history).hasSize(60);

        List<Delivered> historical = DELIVERED.stream().filter(d -> history.contains(d.sessionId())).toList();
        // cada jornada del historial entrega su apertura, y 9 de ellas un aviso
        assertThat(historical.stream().filter(d -> d.kind().equals("snapshot")).map(Delivered::sessionId)
                .collect(Collectors.toSet())).hasSize(60);
        assertThat(historical.stream().filter(d -> d.kind().equals("warning")).map(Delivered::sessionId)
                .collect(Collectors.toSet())).hasSize(9);
        assertThat(historical).allSatisfy(d -> assertThat(d.templateOnly()).as(d.toString()).isTrue());

        List<Delivered> todaysWarnings = DELIVERED.stream()
                .filter(d -> d.kind().equals("warning") && !history.contains(d.sessionId())).toList();
        assertThat(todaysWarnings).isNotEmpty().allSatisfy(d -> assertThat(d.templateOnly()).isFalse());
    }

    /**
     * La membresía SSO sembrada deja al responsable de Quantum operar como en el portal: las llamadas
     * de la pantalla /sso/exposure (sus operarios, sus jornadas y lecturas) y abrir y cerrar jornadas.
     * Va al final porque cierra y reabre la jornada de un operario.
     */
    @Test
    @Order(Integer.MAX_VALUE)
    void theQuantumSsoCanReadExposureAndOpenAndCloseSessions() throws Exception {
        long org = org();
        String token = ssoToken();
        DemoExposurePlan.Worker w = DemoExposurePlan.WORKERS.get(2); // operario4: sin avisos, sin evaluación
        long workerId = users.findByEmail(w.email()).orElseThrow().getId();
        String seeded = exposures.currentExposure(org, workerId).orElseThrow().sessionId();

        // lo que pide la pantalla /sso/exposure del portal
        mvc.perform(as(token, get("/api/sso/workers"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].email", hasItem(w.email())));
        mvc.perform(as(token, get(PD + "/workers/" + workerId + "/sessions"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].id", hasItem(seeded)));
        String detail = mvc.perform(as(token, get(PD + "/sessions/" + seeded))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        mvc.perform(as(token, get(PD + "/sessions/" + seeded + "/readings"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1));

        // cerrar la jornada sembrada y abrir otra con el mismo dosímetro y puesto
        mvc.perform(as(token, post(PD + "/sessions/" + seeded + "/close"))).andExpect(status().is2xxSuccessful())
                .andExpect(jsonPath("$.data.state").value("CLOSING"));
        Number deviceId = JsonPath.read(detail, "$.data.deviceId");
        Number positionId = JsonPath.read(detail, "$.data.jobPositionId");
        String opened = mvc.perform(as(token, post(PD + "/sessions").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workerId\":%d,\"deviceId\":%d,\"jobPositionId\":%d}"
                                .formatted(workerId, deviceId.longValue(), positionId.longValue()))))
                .andExpect(status().is2xxSuccessful())
                .andExpect(jsonPath("$.data.state").value("OPEN"))
                .andReturn().getResponse().getContentAsString();
        String newId = JsonPath.read(opened, "$.data.id");
        mvc.perform(as(token, post(PD + "/sessions/" + newId + "/close"))).andExpect(status().is2xxSuccessful());

        // conceder otra vez la membresía (otro arranque) no falla ni la cambia
        seeder.seed();
        mvc.perform(as(token, get(PD + "/sessions/" + newId))).andExpect(status().isOk());
    }

    @Test
    void historicalAlertsAreAcknowledgedAndResolvedAndOnlyTodaysTwoStayPending() {
        drainRelay(); // entrega también los avisos de las jornadas abiertas hoy
        Set<String> historySessions = demoHistory().stream().map(ClosedSession::sessionId)
                .collect(Collectors.toSet());
        List<AlertDto> alerts = DemoExposurePlan.WORKERS.stream()
                .flatMap(w -> alarms.forWorker(w.email()).stream()).toList();

        // 1) historial: 9 avisos + 1 excedencia, todos acusados y resueltos
        List<AlertDto> historical = alerts.stream().filter(a -> historySessions.contains(a.sessionId())).toList();
        assertThat(historical).hasSize(10);
        assertThat(historical.stream().filter(a -> "danger".equals(a.type()))).hasSize(1);
        assertThat(historical).allSatisfy(a -> {
            assertThat(a.acknowledgedAt()).isNotNull();
            assertThat(a.resolved()).isTrue();
            assertThat(a.escalatedAt()).isNull();
        });

        // 2) el escalamiento automático no tiene nada que escalar, ni pasado el minuto de acuse
        assertThat(escalation.escalateOverdue(LocalDateTime.now().plusMinutes(2))).isZero();

        // 3) pendientes: exactamente los 2 avisos de las jornadas abiertas hoy (operario1 y operario3)
        List<Long> workers = demoWorkerIds();
        List<AlertDto> pending = alerts.stream().filter(a -> !Boolean.TRUE.equals(a.resolved())).toList();
        assertThat(pending).hasSize(2).allSatisfy(a -> {
            assertThat(a.type()).isEqualTo("warning");
            assertThat(a.acknowledgedAt()).isNull();
            assertThat(historySessions).doesNotContain(a.sessionId());
        });
        assertThat(pending).extracting(AlertDto::workerId).containsExactlyInAnyOrder(workers.get(0), workers.get(1));
    }
}
