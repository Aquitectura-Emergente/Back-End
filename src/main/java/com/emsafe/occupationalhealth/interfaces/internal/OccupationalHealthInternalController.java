package com.emsafe.occupationalhealth.interfaces.internal;

import com.emsafe.occupationalhealth.application.events.EventEnvelope;
import com.emsafe.occupationalhealth.application.events.inbound.RotationSuggested;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Hechos que llegan de otros servicios. Hoy uno: el {@code RotationSuggested} del microservicio
 * AI Forecasting, que antes {@code ForecastingOutboxRelay} publicaba en proceso.
 *
 * <p>A diferencia del inbox ADMIN ({@code /api/v1/occupational-health/inbox}), aquí el
 * <b>sobre viaja entero</b>: el {@code eventId} es el del outbox de AI Forecasting, y de él depende
 * que {@code InboxDeduplicator} reconozca un reintento y no abra dos propuestas. El inbox ADMIN
 * genera un sobre nuevo en cada llamada, así que no sirve para entregas con reintento.</p>
 *
 * <p>El evento se publica de forma síncrona: si el handler falla, la excepción sale como error
 * HTTP y AI Forecasting deja el hecho pendiente para la pasada siguiente.</p>
 */
@Hidden
@RestController
@RequestMapping("/internal/occupational-health")
@RequiredArgsConstructor
public class OccupationalHealthInternalController {

    private final ApplicationEventPublisher events;

    public record Envelope(@NotBlank String eventId, Integer schemaVersion, @NotNull Long organizationId,
                           @NotNull LocalDateTime occurredAt, String correlationId, String causationId) {
    }

    public record RotationSuggestedMessage(@Valid @NotNull Envelope envelope, String suggestionId,
                                           @NotNull Long workerId, List<Long> candidateWorkerIds,
                                           LocalDateTime projectedExceedanceAt, String criticality,
                                           String rationale, String sessionId) {
    }

    @PostMapping("/rotation-suggested")
    public ResponseEntity<Void> rotationSuggested(@Valid @RequestBody RotationSuggestedMessage m) {
        Envelope e = m.envelope();
        events.publishEvent(new RotationSuggested(
                new EventEnvelope(e.eventId(), e.schemaVersion() == null ? 1 : e.schemaVersion(),
                        e.organizationId(), e.occurredAt(),
                        e.correlationId() == null ? e.eventId() : e.correlationId(), e.causationId()),
                m.suggestionId(), m.workerId(),
                m.candidateWorkerIds() == null ? List.of() : m.candidateWorkerIds(),
                m.projectedExceedanceAt(), m.criticality(), m.rationale(), m.sessionId()));
        return ResponseEntity.status(HttpStatus.ACCEPTED).build();
    }
}
