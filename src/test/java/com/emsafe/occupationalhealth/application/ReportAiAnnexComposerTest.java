package com.emsafe.occupationalhealth.application;

import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex;
import com.emsafe.occupationalhealth.domain.model.ReportPeriod;
import com.emsafe.occupationalhealth.domain.model.ReportScope;
import com.emsafe.occupationalhealth.domain.services.PeriodInsightsPort;
import com.emsafe.occupationalhealth.domain.services.ReportNamesPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Si la IA cae, el reporte sigue: el anexo nunca hace fallar la emisión. */
class ReportAiAnnexComposerTest {

    private static final ReportPeriod PERIOD = ReportPeriod.of(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));

    private final ReportNamesPort names = new ReportNamesPort() {
        public Optional<String> personName(Long id) {
            return Optional.empty();
        }
        public Optional<String> zoneName(Long id) {
            return Optional.empty();
        }
        public Map<Long, String> workerNames(Long org) {
            return Map.of(12L, "Carlos Rojas");
        }
    };

    @Test
    @DisplayName("AI Forecasting caído: anexo no disponible, sin excepción")
    void failureYieldsUnavailable() {
        ReportAiAnnexComposer composer = new ReportAiAnnexComposer((org, p) -> {
            throw new IllegalStateException("timeout");
        }, names);

        ReportAiAnnex annex = composer.compose(8L, ReportScope.WORKER, 12L, PERIOD);

        assertThat(annex.isAvailable()).isFalse();
        assertThat(annex.getNote()).isEqualTo(ReportAiAnnex.UNAVAILABLE_NOTE);
    }

    @Test
    @DisplayName("AI Forecasting no desplegado: anexo no disponible")
    void notDeployedYieldsUnavailable() {
        ReportAiAnnex annex = new ReportAiAnnexComposer((org, p) -> Optional.empty(), names)
                .compose(8L, ReportScope.PLANT_ZONE, null, PERIOD);

        assertThat(annex.isAvailable()).isFalse();
    }

    @Test
    @DisplayName("con respuesta, el anexo se recorta al trabajador")
    void answerIsScoped() {
        PeriodInsightsPort port = (org, p) -> Optional.of(new PeriodInsightsPort.Snapshot("LLM", "gemini-x",
                Instant.parse("2026-11-30T20:00:00Z"), "Aviso.", "Carlos Rojas lideró.",
                List.of(new PeriodInsightsPort.Finding("Carlos Rojas superó la advertencia.", "ATENCION"),
                        new PeriodInsightsPort.Finding("Otra cosa.", "INFO")),
                List.of(), null));

        ReportAiAnnex annex = new ReportAiAnnexComposer(port, names).compose(8L, ReportScope.WORKER, 12L, PERIOD);

        assertThat(annex.isAvailable()).isTrue();
        assertThat(annex.isLlm()).isTrue();
        assertThat(annex.getFindings()).hasSize(1);
    }
}
