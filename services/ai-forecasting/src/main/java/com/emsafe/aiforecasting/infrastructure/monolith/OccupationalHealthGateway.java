package com.emsafe.aiforecasting.infrastructure.monolith;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Hacia Occupational Health, que sigue en el monolito. Una entrega fallida lanza excepción: el relay
 * la deja pendiente y la reintenta, y el inbox de allí deduplica por {@code eventId}.
 */
public interface OccupationalHealthGateway {

    String ROTATION_SUGGESTED_PATH = "/internal/occupational-health/rotation-suggested";

    record Envelope(String eventId, int schemaVersion, Long organizationId, LocalDateTime occurredAt,
                    String correlationId, String causationId) {
    }

    /** {@code sessionId}: la jornada evaluada; nulo en los eventos del outbox anteriores al 2026-12-01. */
    record RotationSuggestedMessage(Envelope envelope, String suggestionId, Long workerId,
                                    List<Long> candidateWorkerIds, LocalDateTime projectedExceedanceAt,
                                    String criticality, String rationale, String sessionId) {
    }

    void rotationSuggested(RotationSuggestedMessage message);

    /** La entrega real, por HTTP. */
    final class Http implements OccupationalHealthGateway {
        private final MonolithClient monolith;

        public Http(MonolithClient monolith) {
            this.monolith = monolith;
        }

        @Override
        public void rotationSuggested(RotationSuggestedMessage message) {
            monolith.post(ROTATION_SUGGESTED_PATH, message);
        }
    }
}
