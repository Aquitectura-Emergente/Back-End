package com.emsafe.occupationalhealth.infrastructure.outbox;

import com.emsafe.occupationalhealth.application.events.ShiftUpdated;
import com.emsafe.shared.integration.AiForecastingClient;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.ZoneOffset;

/**
 * Escribe cada {@code ShiftUpdated} en {@code occupational_health_outbox}, <b>dentro de la misma
 * transacción</b> que lo produjo ({@code BEFORE_COMMIT}): o se confirman el cambio de turno y el hecho,
 * o ninguno. Lo entrega después {@link ShiftUpdatedOutboxRelay}.
 *
 * <p>Sustituye al {@code ShiftUpdatedEventListener} que AI Forecasting tenía en este proceso. Aquél era
 * {@code AFTER_COMMIT} y se tragaba los fallos porque no había outbox: si AI Forecasting fallaba, el
 * cambio de zona se perdía. Ahora se reintenta.</p>
 *
 * <p>No escribe nada si AI Forecasting no está desplegado (no hay URL), ni si el turno no tiene
 * jornada: el inbox exige {@code sessionId} y sin ella no tiene a qué aplicarlo.</p>
 */
@Component
public class ShiftUpdatedOutboxWriter {

    public static final String SHIFT_UPDATED = "ShiftUpdated";
    private static final Logger log = LoggerFactory.getLogger(ShiftUpdatedOutboxWriter.class);

    private final OccupationalHealthOutboxRepository outbox;
    private final AiForecastingClient aiForecasting;
    private final ObjectMapper json;

    public ShiftUpdatedOutboxWriter(OccupationalHealthOutboxRepository outbox, AiForecastingClient aiForecasting,
                                    ObjectMapper json) {
        this.outbox = outbox;
        this.aiForecasting = aiForecasting;
        this.json = json;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    public void on(ShiftUpdated event) {
        if (!aiForecasting.enabled()) return;
        if (event.sessionId() == null || event.sessionId().isBlank()) {
            log.debug("ShiftUpdated {} has no exposure session; nothing to send to AI Forecasting",
                    event.envelope().eventId());
            return;
        }
        if (outbox.existsById(event.envelope().eventId())) return;
        outbox.save(new OccupationalHealthOutboxEvent(event.envelope().eventId(), event.envelope().organizationId(),
                SHIFT_UPDATED, write(toBody(event)), event.envelope().occurredAt().toInstant(ZoneOffset.UTC)));
    }

    /**
     * La zona viaja como texto porque en AI Forecasting es un identificador opaco que solo se compara por
     * igualdad: el id decimal de {@code plant_zones}. Si no coincidiera con el de los demás productores,
     * la búsqueda de candidatos de rotación no encontraría a nadie y no habría error que lo delatara.
     */
    static AiForecastingClient.ShiftUpdated toBody(ShiftUpdated e) {
        return new AiForecastingClient.ShiftUpdated(
                e.envelope().eventId(),
                e.envelope().correlationId(),
                e.envelope().organizationId(),
                e.workerId(),
                e.sessionId(),
                e.newZoneId() != null ? String.valueOf(e.newZoneId()) : null,
                e.newPositionId(),
                null);
    }

    private String write(Object body) {
        try {
            return json.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize ShiftUpdated", e);
        }
    }
}
