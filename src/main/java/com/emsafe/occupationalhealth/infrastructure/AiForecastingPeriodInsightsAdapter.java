package com.emsafe.occupationalhealth.infrastructure;

import com.emsafe.occupationalhealth.domain.model.ReportPeriod;
import com.emsafe.occupationalhealth.domain.services.PeriodInsightsPort;
import com.emsafe.shared.integration.AiForecastingClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * {@link PeriodInsightsPort} contra el microservicio AI Forecasting
 * ({@code POST /analytics/organizations/{id}/insights}, sin refresh), con el token de servicio.
 * Capa anticorrupción: traduce el contrato en español del servicio al del dominio.
 */
@Component
@RequiredArgsConstructor
public class AiForecastingPeriodInsightsAdapter implements PeriodInsightsPort {

    private final AiForecastingClient client;

    @Override
    public Optional<Snapshot> periodInsights(Long organizationId, ReportPeriod period) {
        if (!client.enabled()) return Optional.empty();
        return client.periodInsights(organizationId, period.getFrom(), period.getTo(),
                        ReportPeriod.REPORT_ZONE.getId())
                .map(i -> new Snapshot(i.generatedBy(), i.model(), i.generatedAt(), i.disclaimer(), i.resumen(),
                        i.hallazgos() == null ? List.of() : i.hallazgos().stream()
                                .map(h -> new Finding(h.texto(), h.nivel())).toList(),
                        i.recomendaciones() == null ? List.of() : i.recomendaciones().stream()
                                .map(r -> new Recommendation(r.accion(), r.motivo(), r.prioridad(),
                                        r.operariosAfectados() == null ? List.of() : r.operariosAfectados()))
                                .toList(),
                        i.calidadDatos()));
    }
}
