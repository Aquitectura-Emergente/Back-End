package com.emsafe.occupationalhealth.domain.model;

import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex.AnnexFinding;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** El anexo de IA tiene su propia huella y no toca la de las cifras oficiales. */
class ReportAiAnnexTest {

    private static ReportAiAnnex annex(String summary) {
        return ReportAiAnnex.available(7L, ReportAiAnnex.GENERATED_BY_LLM, "gemini-x",
                LocalDateTime.of(2026, 11, 30, 20, 0, 0, 123_456_789), "Aviso.", summary,
                List.of(new AnnexFinding("Hallazgo", "INFO")), List.of(), null);
    }

    private static ComplianceReport report(Long id, Long org) {
        ComplianceReport report = new ComplianceReportFactory().forWorker(org, 11L,
                ReportPeriod.of(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)), 1, 99L, List.of(),
                List.of(ClosedSessionRecord.builder().organizationId(org).sessionId("s1").workerId(11L)
                        .finalDose(DoseSnapshot.of(new BigDecimal("400"), "uT*s", "M1", new BigDecimal("800")))
                        .finalizedAt(LocalDateTime.of(2026, 11, 10, 18, 0)).build()),
                List.of());
        ReflectionTestUtils.setField(report, "id", id);
        return report;
    }

    @Test
    @DisplayName("la huella cambia con el texto y se verifica")
    void digestCoversTheText() {
        ReportAiAnnex a = annex("Resumen A");
        ReportAiAnnex b = annex("Resumen B");

        assertThat(a.getContentDigestAlgorithm()).isEqualTo("SHA-256");
        assertThat(a.getContentDigest()).hasSize(64).isNotEqualTo(b.getContentDigest());
        assertThat(a.verifyContent()).isTrue();

        ReflectionTestUtils.setField(a, "summary", "Resumen manipulado");
        assertThat(a.verifyContent()).isFalse();
    }

    @Test
    @DisplayName("el instante se guarda en microsegundos, como DATETIME(6)")
    void generatedAtIsTruncatedToMicros() {
        assertThat(annex("x").getGeneratedAt().getNano()).isEqualTo(123_456_000);
    }

    @Test
    @DisplayName("el anexo no entra en el digest de las cifras oficiales")
    void annexDoesNotChangeTheReportDigest() {
        ComplianceReport report = report(1L, 7L);
        String before = report.getEvidenceDigest().getValue();

        annex("Resumen").attachTo(report);

        assertThat(report.getEvidenceDigest().getValue()).isEqualTo(before);
        assertThat(report.verifyEvidence()).isTrue();
    }

    @Test
    @DisplayName("sin IA queda la nota de no disponible, con huella")
    void unavailableAnnexCarriesTheNote() {
        ReportAiAnnex a = ReportAiAnnex.unavailable(7L);

        assertThat(a.isAvailable()).isFalse();
        assertThat(a.getNote()).isEqualTo("Análisis con IA no disponible al momento de la emisión");
        assertThat(a.getGeneratedBy()).isNull();
        assertThat(a.verifyContent()).isTrue();
    }

    @Test
    @DisplayName("un anexo solo se liga una vez y a un reporte de su organización")
    void attachesOnceToItsOwnOrganization() {
        ReportAiAnnex a = annex("x");
        assertThatThrownBy(() -> a.attachTo(report(1L, 99L))).isInstanceOf(MitigationRuleException.class);

        a.attachTo(report(1L, 7L));
        assertThat(a.getReportId()).isEqualTo(1L);
        assertThatThrownBy(() -> a.attachTo(report(2L, 7L))).isInstanceOf(MitigationRuleException.class);
    }

    @Test
    @DisplayName("las reglas automáticas no guardan modelo")
    void fallbackHasNoModel() {
        ReportAiAnnex a = ReportAiAnnex.available(7L, ReportAiAnnex.GENERATED_BY_FALLBACK, "gemini-x",
                null, "Aviso.", "R", List.of(), List.of(), null);
        assertThat(a.isLlm()).isFalse();
        assertThat(a.getModel()).isNull();
    }
}
