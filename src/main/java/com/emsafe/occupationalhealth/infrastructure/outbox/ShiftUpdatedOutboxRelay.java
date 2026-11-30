package com.emsafe.occupationalhealth.infrastructure.outbox;

import com.emsafe.shared.integration.AiForecastingClient;
import com.emsafe.shared.integration.AiForecastingClient.DeliveryException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;

/**
 * Drena {@code occupational_health_outbox} hacia el inbox de AI Forecasting.
 *
 * <p>Qué se hace con cada respuesta:</p>
 * <ul>
 *   <li><b>2xx</b> (incluido un duplicado): entregado.</li>
 *   <li><b>409</b>: AI Forecasting no sigue esa sesión. Puede ser que su apertura aún no le haya llegado,
 *       así que se reintenta hasta {@value #MAX_CONFLICT_ATTEMPTS} veces; después se abandona, que es
 *       lo que hacía el listener en proceso al recibir el 409 (un operario puede rotar sin que AI
 *       Forecasting siga su sesión, y eso no es un error).</li>
 *   <li><b>Otro 4xx definitivo</b> (cuerpo inválido): se abandona con el motivo; reintentarlo no
 *       cambiaría nada.</li>
 *   <li><b>Sin respuesta, 5xx, 401/403</b>: pendiente, sin límite. El servicio puede estar dormido o
 *       desplegándose y el hecho es bueno.</li>
 * </ul>
 * Cada evento va en su propia transacción: un fallo no deshace lo ya entregado en la pasada.
 */
@Component
@ConditionalOnProperty(name = "emsafe.occupational-health.outbox-relay-enabled", havingValue = "true",
        matchIfMissing = true)
public class ShiftUpdatedOutboxRelay {

    static final int MAX_CONFLICT_ATTEMPTS = 5;
    private static final int BATCH = 50;
    private static final Logger log = LoggerFactory.getLogger(ShiftUpdatedOutboxRelay.class);

    private final OccupationalHealthOutboxRepository outbox;
    private final AiForecastingClient aiForecasting;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate tx;

    public ShiftUpdatedOutboxRelay(OccupationalHealthOutboxRepository outbox, AiForecastingClient aiForecasting,
                                   ObjectMapper json, Clock clock, PlatformTransactionManager transactions) {
        this.outbox = outbox;
        this.aiForecasting = aiForecasting;
        this.json = json;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactions);
    }

    @Scheduled(fixedDelayString = "${emsafe.occupational-health.outbox-relay-delay-ms:5000}")
    public void drainScheduled() {
        try {
            drainOnce();
        } catch (RuntimeException e) {
            log.warn("Occupational Health outbox relay pass failed: {}", e.toString());
        }
    }

    /** @return eventos entregados en esta pasada */
    public synchronized int drainOnce() {
        if (!aiForecasting.enabled()) return 0;
        List<String> pending = tx.execute(status -> outbox
                .findByPublishedAtIsNullOrderByOccurredAtAsc(PageRequest.of(0, BATCH)).stream()
                .map(OccupationalHealthOutboxEvent::getId).toList());
        int delivered = 0;
        for (String id : pending == null ? List.<String>of() : pending) {
            Boolean ok = tx.execute(status -> outbox.findById(id).filter(e -> e.getPublishedAt() == null)
                    .map(this::deliver).orElse(false));
            if (Boolean.TRUE.equals(ok)) delivered++;
        }
        if (delivered > 0) {
            log.info("Occupational Health relay delivered {} of {} pending event(s) to AI Forecasting",
                    delivered, pending.size());
        }
        return delivered;
    }

    private boolean deliver(OccupationalHealthOutboxEvent event) {
        try {
            aiForecasting.shiftUpdated(json.readValue(event.getPayload(), AiForecastingClient.ShiftUpdated.class));
            event.delivered(clock.instant());
            return true;
        } catch (DeliveryException e) {
            if (e.isConflict() && event.getAttempts() + 1 >= MAX_CONFLICT_ATTEMPTS) {
                log.info("AI Forecasting does not track session of ShiftUpdated {}; giving up after {} attempts",
                        event.getId(), event.getAttempts() + 1);
                event.abandoned(clock.instant(), e.getMessage());
            } else if (e.isPermanent()) {
                log.warn("AI Forecasting rejected ShiftUpdated {}: {}", event.getId(), e.getMessage());
                event.abandoned(clock.instant(), e.getMessage());
            } else {
                log.debug("ShiftUpdated {} stays pending: {}", event.getId(), e.getMessage());
                event.failed(e.getMessage());
            }
            return false;
        } catch (java.io.IOException e) {
            event.abandoned(clock.instant(), "corrupt payload: " + e.getMessage());
            return false;
        }
    }
}
