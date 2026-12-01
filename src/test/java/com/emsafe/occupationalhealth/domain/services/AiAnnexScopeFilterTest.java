package com.emsafe.occupationalhealth.domain.services;

import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex;
import com.emsafe.occupationalhealth.domain.model.ReportScope;
import com.emsafe.occupationalhealth.domain.services.PeriodInsightsPort.Finding;
import com.emsafe.occupationalhealth.domain.services.PeriodInsightsPort.Recommendation;
import com.emsafe.occupationalhealth.domain.services.PeriodInsightsPort.Snapshot;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** El anexo de IA respeta el alcance del reporte (RF32, RNF11). */
class AiAnnexScopeFilterTest {

    private static final Long ORG = 8L;
    private static final Long CARLOS = 12L;
    private static final Long ANA = 16L;
    private static final Map<Long, String> NAMES = Map.of(CARLOS, "Carlos Rojas", ANA, "Ana Torres",
            20L, "Ana");

    private static Snapshot insights() {
        return new Snapshot("FALLBACK", null, Instant.parse("2026-11-30T20:00:00Z"), "Aviso.",
                "Carlos Rojas y Ana Torres concentraron la exposición; el operario #99 no tuvo jornadas.",
                List.of(new Finding("Carlos Rojas superó la advertencia en 3 jornadas.", "ATENCION"),
                        new Finding("Ana Torres superó el límite.", "CRITICO"),
                        new Finding("El 20 % de las jornadas estuvo cerca del límite.", "INFO"),
                        new Finding("Hubo jornadas largas del operario #12.", "INFO")),
                List.of(new Recommendation("Rotar a Ana Torres", "Excedencia", "ALTA", List.of(ANA)),
                        new Recommendation("Acortar los turnos", "Advertencias repetidas", "MEDIA", List.of(CARLOS)),
                        new Recommendation("Revisar el blindaje de la nave", "Zona caliente", "BAJA", List.of())),
                "Cobertura incompleta en 1 jornada de Ana Torres.");
    }

    @Test
    @DisplayName("por trabajador: solo lo que lo menciona, y los demás operarios se ocultan")
    void workerReportKeepsOnlyWhatConcernsTheWorker() {
        ReportAiAnnex annex = AiAnnexScopeFilter.compose(ORG, ReportScope.WORKER, CARLOS, insights(), NAMES);

        assertThat(annex.getSummary()).isEqualTo(
                "Carlos Rojas y [otro operario] concentraron la exposición; el [otro operario] no tuvo jornadas.");
        assertThat(annex.getFindings()).extracting(ReportAiAnnex.AnnexFinding::text).containsExactly(
                "Carlos Rojas superó la advertencia en 3 jornadas.",
                "Hubo jornadas largas del operario #12.");
        assertThat(annex.getRecommendations()).extracting(ReportAiAnnex.AnnexRecommendation::action)
                .containsExactly("Acortar los turnos");
        assertThat(annex.getDataQuality()).isEqualTo("Cobertura incompleta en 1 jornada de [otro operario].");
        assertThat(annex.getGeneratedAt()).isEqualTo(LocalDateTime.of(2026, 11, 30, 20, 0));
    }

    @Test
    @DisplayName("por zona: ningún hallazgo ni recomendación individual y ningún nombre")
    void zoneReportCarriesNoIndividualData() {
        ReportAiAnnex annex = AiAnnexScopeFilter.compose(ORG, ReportScope.PLANT_ZONE, null, insights(), NAMES);

        assertThat(annex.getSummary()).isEqualTo(
                "[operario] y [operario] concentraron la exposición; el [operario] no tuvo jornadas.");
        assertThat(annex.getFindings()).extracting(ReportAiAnnex.AnnexFinding::text)
                .containsExactly("El 20 % de las jornadas estuvo cerca del límite.");
        assertThat(annex.getRecommendations()).extracting(ReportAiAnnex.AnnexRecommendation::action)
                .containsExactly("Revisar el blindaje de la nave");
        assertThat(annex.getDataQuality()).doesNotContain("Ana");
    }

    @Test
    @DisplayName("un nombre corto no rompe uno largo que lo contiene")
    void longerNamesAreReplacedFirst() {
        assertThat(AiAnnexScopeFilter.redact("Ana Torres y Ana", null, NAMES))
                .isEqualTo("[operario] y [operario]");
    }

    @Test
    @DisplayName("un nombre solo cuenta como palabra completa: «Ana» no está en «semana»")
    void namesMatchWholeWordsOnly() {
        assertThat(AiAnnexScopeFilter.redact("Esta semana, Ana y ANA.", null, Map.of(20L, "Ana")))
                .isEqualTo("Esta semana, [operario] y [operario].");
        assertThat(AiAnnexScopeFilter.mentions("la semana pasada", 20L, "Ana")).isFalse();
    }

    @Test
    @DisplayName("«operario #12» no se confunde con «operario #120»")
    void workerReferenceMatchesWholeIds() {
        assertThat(AiAnnexScopeFilter.mentions("el operario #120", 12L, null)).isFalse();
        assertThat(AiAnnexScopeFilter.mentions("el Operario #12.", 12L, null)).isTrue();
    }
}
