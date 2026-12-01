package com.emsafe.shared.integration;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * El inbox del microservicio AI Forecasting ({@code services/ai-forecasting}), visto desde el
 * monolito. Lo usan los dos relays que antes le entregaban en proceso:
 * {@code DosimetryOutboxRelay} (apertura de jornada y aviso de exposición) y
 * {@code ShiftUpdatedOutboxRelay} (cambios de turno de Occupational Health).
 *
 * <p>Toda entrega que no termine en 2xx lanza {@link DeliveryException}: quien llama es un relay con
 * outbox, y su oficio es dejar el hecho pendiente y reintentarlo. El inbox deduplica por
 * {@code eventId}, así que reintentar no duplica nada.</p>
 *
 * <p>Los cuerpos son los de {@code ForecastingRequests} del servicio; los campos se llaman igual que
 * los comandos que el relay construía antes.</p>
 *
 * <p>Además lee el análisis del periodo ({@link #periodInsights}) para el anexo consultivo del
 * reporte de cumplimiento de Occupational Health.</p>
 */
public interface AiForecastingClient {

    String SNAPSHOT_PATH = "/api/v1/ai-forecasting/inbox/exposure-snapshot";
    String WARNING_PATH = "/api/v1/ai-forecasting/inbox/exposure-warning-raised";
    String SHIFT_UPDATED_PATH = "/api/v1/ai-forecasting/inbox/shift-updated";
    String INSIGHTS_PATH = "/api/v1/ai-forecasting/analytics/organizations/{organizationId}/insights";

    /** {@code false} si no hay URL configurada: AI Forecasting no está desplegado y no se le entrega nada. */
    boolean enabled();

    void exposureSnapshot(ExposureSnapshot body);

    void exposureWarningRaised(ExposureWarningRaised body);

    void shiftUpdated(ShiftUpdated body);

    /**
     * El "Análisis con IA" del periodo, tal como lo ve el SSO en el portal. Sin {@code refresh}: si el
     * SSO lo pidió hace menos de 10 min para el mismo periodo y zona, AI Forecasting devuelve el mismo.
     *
     * @return vacío si AI Forecasting no está desplegado (sin URL)
     * @throws DeliveryException si no responde o no contesta 2xx
     */
    default Optional<PeriodInsights> periodInsights(Long organizationId, LocalDate from, LocalDate to, String zone) {
        return Optional.empty();
    }

    /** Sin servicio: no entrega nada y {@link #enabled()} es {@code false}. */
    static AiForecastingClient disabled() {
        return new AiForecastingClient() {
            @Override
            public boolean enabled() {
                return false;
            }

            @Override
            public void exposureSnapshot(ExposureSnapshot body) {
            }

            @Override
            public void exposureWarningRaised(ExposureWarningRaised body) {
            }

            @Override
            public void shiftUpdated(ShiftUpdated body) {
            }
        };
    }

    record ExposureSnapshot(String eventId, String correlationId, Long organizationId, Long workerId,
                            String sessionId, String zoneId, Long positionId, BigDecimal accumulatedIndex,
                            BigDecimal limitIndex, Instant sessionStartedAt, Instant plannedShiftEnd,
                            Instant capturedAt) {
    }

    record ExposureWarningRaised(String eventId, String correlationId, Long organizationId, String sessionId,
                                 Long workerId, BigDecimal accumulatedIndex, BigDecimal limitIndex,
                                 Long limitVersionId, Instant capturedAt, String methodId, String unit) {
    }

    record ShiftUpdated(String eventId, String correlationId, Long organizationId, Long workerId,
                        String sessionId, String zoneId, Long positionId, Instant plannedShiftEnd) {
    }

    /**
     * {@code InsightsResources.Insights} del servicio: los nombres en español son los del contrato.
     * {@code generatedBy}: LLM (Gemini) o FALLBACK (reglas deterministas).
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record PeriodInsights(Long organizationId, String generatedBy, String model, Instant generatedAt,
                          String disclaimer, String resumen, List<Hallazgo> hallazgos,
                          List<Recomendacion> recomendaciones, String calidadDatos) {
    }

    /** {@code nivel}: INFO, ATENCION o CRITICO. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Hallazgo(String texto, String nivel) {
    }

    /** {@code prioridad}: ALTA, MEDIA o BAJA. {@code operariosAfectados}: workerIds. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Recomendacion(String accion, String motivo, String prioridad, List<Long> operariosAfectados) {
    }

    /** La entrega no terminó en 2xx. {@code status} es 0 si ni siquiera hubo respuesta. */
    class DeliveryException extends RuntimeException {
        private final int status;

        public DeliveryException(int status, String message, Throwable cause) {
            super(message, cause);
            this.status = status;
        }

        public int status() {
            return status;
        }

        /** 409: el inbox aún no conoce la sesión (la apertura va detrás en la cola). */
        public boolean isConflict() {
            return status == 409;
        }

        /** Un 4xx que no sea 401/403/408/409/429: reintentarlo no cambiaría nada. */
        public boolean isPermanent() {
            return status >= 400 && status < 500 && status != 401 && status != 403 && status != 408
                    && status != 409 && status != 429;
        }
    }
}
