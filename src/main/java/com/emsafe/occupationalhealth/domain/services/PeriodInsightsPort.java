package com.emsafe.occupationalhealth.domain.services;

import com.emsafe.occupationalhealth.domain.model.ReportPeriod;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * El análisis consultivo del período que produce AI Forecasting, para el anexo del reporte de
 * cumplimiento. Es un puerto para que el dominio no conozca el microservicio ni su contrato HTTP.
 */
public interface PeriodInsightsPort {

    /**
     * El análisis del período (días de Lima) de toda la organización.
     *
     * @return vacío si AI Forecasting no está desplegado
     * @throws RuntimeException si no responde o falla: quien llama decide cómo seguir
     */
    Optional<Snapshot> periodInsights(Long organizationId, ReportPeriod period);

    /** {@code generatedBy}: LLM o FALLBACK. Los textos nombran a los operarios por su nombre o "operario #id". */
    record Snapshot(String generatedBy, String model, Instant generatedAt, String disclaimer, String summary,
                    List<Finding> findings, List<Recommendation> recommendations, String dataQuality) {
    }

    record Finding(String text, String level) {
    }

    /** {@code workerIds}: los operarios afectados. */
    record Recommendation(String action, String reason, String priority, List<Long> workerIds) {
    }
}
