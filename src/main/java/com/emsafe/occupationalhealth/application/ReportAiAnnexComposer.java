package com.emsafe.occupationalhealth.application;

import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex;
import com.emsafe.occupationalhealth.domain.model.ReportPeriod;
import com.emsafe.occupationalhealth.domain.model.ReportScope;
import com.emsafe.occupationalhealth.domain.services.AiAnnexScopeFilter;
import com.emsafe.occupationalhealth.domain.services.PeriodInsightsPort;
import com.emsafe.occupationalhealth.domain.services.ReportNamesPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Prepara el anexo de IA de un reporte que se va a emitir.
 *
 * <p>Se llama <b>antes</b> de la transacción que guarda el reporte: la llamada a AI Forecasting
 * puede tardar decenas de segundos (Gemini) y no debe retener una conexión a la base.</p>
 *
 * <p>Nunca falla: si AI Forecasting no está desplegado, no responde o contesta con error, el
 * anexo sale con estado UNAVAILABLE y el reporte se emite igual. Regla del equipo: si la IA cae,
 * lo demás sigue funcionando.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportAiAnnexComposer {

    private final PeriodInsightsPort insights;
    private final ReportNamesPort names;

    public ReportAiAnnex compose(Long organizationId, ReportScope scope, Long workerId, ReportPeriod period) {
        try {
            return insights.periodInsights(organizationId, period)
                    .map(snapshot -> AiAnnexScopeFilter.compose(organizationId, scope, workerId, snapshot,
                            names.workerNames(organizationId)))
                    .orElseGet(() -> {
                        log.info("AI annex unavailable for organization {} ({}): AI Forecasting is not deployed",
                                organizationId, period);
                        return ReportAiAnnex.unavailable(organizationId);
                    });
        } catch (RuntimeException e) {
            log.warn("AI annex unavailable for organization {} ({}): {}", organizationId, period, e.toString());
            return ReportAiAnnex.unavailable(organizationId);
        }
    }
}
