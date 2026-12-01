package com.emsafe.personaldosimetry.infrastructure;

import com.emsafe.personaldosimetry.domain.model.DosimetryEvent;
import com.emsafe.personaldosimetry.infrastructure.persistence.DosimetryEventRepository;
import com.emsafe.shared.integration.AiForecastingClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageImpl;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Lo que el relay de Personal Dosimetry le entrega a AI Forecasting, ahora por HTTP. Era el mapeo a
 * {@code UpsertExposureSnapshotCommand} / {@code ExposureWarningRaisedCommand}; los campos son los
 * mismos, y el servicio comprueba con ellos la proyección de 14:40 ({@code AiForecastingApiIntegrationTest}).
 */
class DosimetryOutboxRelayAiForecastingTest {

    private static final Instant NOW = Instant.parse("2026-11-10T12:30:00Z");
    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final DosimetryEventRepository events = mock(DosimetryEventRepository.class);
    private final ApplicationEventPublisher occupationalHealth = mock(ApplicationEventPublisher.class);

    /** Registra lo que se le entrega, o falla si se le pide. */
    static final class Recording implements AiForecastingClient {
        final List<Object> received = new ArrayList<>();
        boolean enabled = true;
        RuntimeException failure;

        @Override public boolean enabled() { return enabled; }
        @Override public void exposureSnapshot(ExposureSnapshot body) { deliver(body); }
        @Override public void exposureWarningRaised(ExposureWarningRaised body) { deliver(body); }
        @Override public void shiftUpdated(ShiftUpdated body) { deliver(body); }

        private void deliver(Object body) {
            if (failure != null) throw failure;
            received.add(body);
        }
    }

    private DosimetryEvent event(String id, String type, Map<String, Object> fields) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>(fields);
        payload.put("schemaVersion", 1);
        DosimetryEvent e = new DosimetryEvent(8L, type, json.writeValueAsString(payload), Instant.parse("2026-11-10T09:00:00Z"));
        ReflectionTestUtils.setField(e, "id", id);
        return e;
    }

    private DosimetryOutboxRelay relay(AiForecastingClient client, DosimetryEvent... pending) {
        when(events.findByPublishedAtIsNullAndEventTypeInOrderByOccurredAtAsc(any(), any()))
                .thenReturn(new PageImpl<>(List.of(pending)));
        return new DosimetryOutboxRelay(events, occupationalHealth, json, Clock.fixed(NOW, ZoneOffset.UTC), client);
    }

    private DosimetryEvent opened() throws Exception {
        return event("ev-open", DosimetryOutboxRelay.SESSION_OPENED, Map.of("sessionId", "S-1", "workerId", 101L,
                "positionId", 10L, "accumulatedIndex", new BigDecimal("0"), "limitIndex", new BigDecimal("12000"),
                "startedAt", Instant.parse("2026-11-10T08:00:00Z")));
    }

    private DosimetryEvent warning() throws Exception {
        return event("ev-warn", DosimetryOutboxRelay.WARNING_RAISED, Map.of("sessionId", "S-1", "workerId", 101L,
                "accumulatedIndex", new BigDecimal("7200"), "limitIndex", new BigDecimal("12000"),
                "limitVersionId", 7L, "capturedAt", Instant.parse("2026-11-10T12:00:00Z"),
                "detectedAt", Instant.parse("2026-11-10T12:00:00Z"), "methodId", "MAGNETIC_TIME_INDEX_V1",
                "unit", "uT*s"));
    }

    @Test
    @DisplayName("la apertura va como snapshot sin zona y con capturedAt = inicio; el aviso, con sus once campos")
    void mapsOpeningAndWarningToTheInboxBodies() throws Exception {
        Recording client = new Recording();
        DosimetryEvent opened = opened();
        DosimetryEvent warning = warning();

        assertThat(relay(client, opened, warning).drainOnce()).isEqualTo(2);

        assertThat(client.received).containsExactly(
                new AiForecastingClient.ExposureSnapshot("ev-open", "ev-open", 8L, 101L, "S-1", null, 10L,
                        new BigDecimal("0.000000"), new BigDecimal("12000.000000"),
                        Instant.parse("2026-11-10T08:00:00Z"), null, Instant.parse("2026-11-10T08:00:00Z")),
                new AiForecastingClient.ExposureWarningRaised("ev-warn", "ev-warn", 8L, "S-1", 101L,
                        new BigDecimal("7200.000000"), new BigDecimal("12000.000000"), 7L,
                        Instant.parse("2026-11-10T12:00:00Z"),
                        "MAGNETIC_TIME_INDEX_V1", "uT*s"));
        assertThat(opened.getPublishedAt()).isEqualTo(NOW);
        assertThat(warning.getPublishedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("los índices viajan con 6 decimales: el inbox rechaza con 400 los que traen más")
    void indexesAreRoundedToTheInboxScale() throws Exception {
        Recording client = new Recording();
        DosimetryEvent warning = event("ev-warn", DosimetryOutboxRelay.WARNING_RAISED, Map.of("sessionId", "S-1",
                "workerId", 101L, "accumulatedIndex", new BigDecimal("275.795982120000"),
                "limitIndex", new BigDecimal("100.000000000000"), "limitVersionId", 7L,
                "capturedAt", Instant.parse("2026-11-10T12:00:00Z"), "methodId", "MAGNETIC_TIME_INDEX_V1",
                "unit", "uT*s"));

        assertThat(relay(client, warning).drainOnce()).isEqualTo(1);

        AiForecastingClient.ExposureWarningRaised sent = (AiForecastingClient.ExposureWarningRaised) client.received.get(0);
        assertThat(sent.accumulatedIndex()).isEqualTo(new BigDecimal("275.795982"));
        assertThat(sent.limitIndex()).isEqualTo(new BigDecimal("100.000000"));
    }

    @Test
    @DisplayName("si AI Forecasting no responde, el hecho queda pendiente para la pasada siguiente")
    void aFailedDeliveryStaysPending() throws Exception {
        Recording client = new Recording();
        client.failure = new AiForecastingClient.DeliveryException(0, "unreachable", null);
        DosimetryEvent warning = warning();

        assertThat(relay(client, warning).drainOnce()).isZero();
        assertThat(warning.getPublishedAt()).isNull();
    }

    @Test
    @DisplayName("sin AI Forecasting desplegado se entrega solo a Occupational Health y se marca")
    void withoutTheServiceOnlyOccupationalHealthIsServed() throws Exception {
        Recording client = new Recording();
        client.enabled = false;
        DosimetryEvent warning = warning();

        assertThat(relay(client, warning).drainOnce()).isEqualTo(1);
        assertThat(client.received).isEmpty();
        assertThat(warning.getPublishedAt()).isEqualTo(NOW);
    }
}
