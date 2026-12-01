package com.emsafe.occupationalhealth.infrastructure;

import com.emsafe.occupationalhealth.domain.model.ClosedSessionRecord;
import com.emsafe.occupationalhealth.domain.model.ComplianceReport;
import com.emsafe.occupationalhealth.domain.model.ComplianceReportFactory;
import com.emsafe.occupationalhealth.domain.model.DoseSnapshot;
import com.emsafe.occupationalhealth.domain.model.MitigationAction;
import com.emsafe.occupationalhealth.domain.model.MitigationOrigin;
import com.emsafe.occupationalhealth.domain.model.MitigationTrigger;
import com.emsafe.occupationalhealth.domain.model.MitigationType;
import com.emsafe.occupationalhealth.domain.model.TriggerKind;
import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex;
import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex.AnnexFinding;
import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex.AnnexRecommendation;
import com.emsafe.occupationalhealth.domain.model.ReportPeriod;
import com.emsafe.occupationalhealth.domain.model.ZoneStatistics;
import com.emsafe.occupationalhealth.domain.services.ReportNamesPort;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** El PDF de cumplimiento se lee como un documento, no como un volcado de ids. */
class PdfReportRendererTest {

    private static final String SESSION = "632e692d-588d-4b33-b4df-f2923217c41c";
    private static final ReportPeriod NOVEMBER =
            ReportPeriod.of(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));

    private final ReportNamesPort names = new ReportNamesPort() {
        public Optional<String> personName(Long id) {
            return id == 18L ? Optional.of("Fabricio Lopez") : id == 11L ? Optional.of("Laura Quispe") : Optional.empty();
        }
        public Optional<String> zoneName(Long id) {
            return Optional.of("Nave 1");
        }
    };

    private final PdfReportRenderer renderer = new PdfReportRenderer(names);

    private static ComplianceReport workerReport() {
        ClosedSessionRecord session = ClosedSessionRecord.builder()
                .organizationId(8L).sessionId(SESSION).workerId(18L)
                .finalDose(DoseSnapshot.of(new BigDecimal("396819.3697"), "uT*s", "MAGNETIC_TIME_INDEX_V1",
                        new BigDecimal("3000")))
                .coverage("64.67% (incompleta)")
                // Terminó el 27 a las 21:30 de Lima (02:30 UTC del 28); se concilió el 1 de diciembre.
                .endedAt(LocalDateTime.of(2026, 11, 28, 2, 30))
                .finalizedAt(LocalDateTime.of(2026, 12, 1, 15, 0))
                .build();
        return new ComplianceReportFactory().forWorker(8L, 18L, NOVEMBER, 1, 11L,
                List.of(), List.of(session), List.of());
    }

    private static ReportAiAnnex fallbackAnnex() {
        return ReportAiAnnex.available(8L, ReportAiAnnex.GENERATED_BY_FALLBACK, null,
                LocalDateTime.of(2026, 11, 30, 20, 0), "Análisis generado con reglas automáticas.",
                "Fabricio Lopez concentró la mayor exposición del período.",
                List.of(new AnnexFinding("Fabricio Lopez superó el límite en 1 jornada.", "CRITICO")),
                List.of(new AnnexRecommendation("Rotar a Fabricio Lopez a un puesto de menor exposición.",
                        "Superó el límite.", "ALTA")),
                "Cobertura incompleta en 1 jornada.");
    }

    private static String text(byte[] pdf, int page) throws Exception {
        return PdfTextExtractor.class.getDeclaredConstructor(PdfReader.class)
                .newInstance(new PdfReader(pdf)).getTextFromPage(page);
    }

    private static int pages(byte[] pdf) throws Exception {
        return new PdfReader(pdf).getNumberOfPages();
    }

    @Test
    void aWorkerReportShowsNamesReadableNumbersAndShortReferences() throws Exception {
        String text = text(renderer.render(workerReport(), null), 1);

        assertThat(text)
                .contains("Por trabajador")
                .contains("Fabricio Lopez")
                .contains("Laura Quispe")
                .contains("396,819 µT·s")
                .contains("632e692d")
                .doesNotContain(SESSION)
                .doesNotContain("WORKER")
                .doesNotContain("uT*s");
    }

    @Test
    void headerFooterDatesAndTraceNotesAreInSpanish() throws Exception {
        byte[] pdf = renderer.render(workerReport(), fallbackAnnex());
        String first = text(pdf, 1);

        assertThat(first)
                .contains("EMSafe")
                .contains("Reporte de cumplimiento")
                .contains("N.º")
                .contains("Versión 1")
                .contains("Página 1 de 2")
                .contains("01/11/2026 – 30/11/2026")
                .contains("27/11/2026")             // la fecha de la jornada en Lima, no la de conciliación
                .doesNotContain("01/12/2026 ·")
                .contains("Cobertura incompleta informada por dosimetría: 64.67% del turno")
                .doesNotContain("Incomplete coverage")
                .contains("Huella digital de las cifras oficiales (SHA-256)")
                .contains("JORNADAS")
                .contains("EXCEDENCIAS");
    }

    @Test
    void theAiAnnexGoesOnItsOwnPageWithItsLabelAndItsOwnDigest() throws Exception {
        ReportAiAnnex annex = fallbackAnnex();
        byte[] pdf = renderer.render(workerReport(), annex);

        assertThat(pages(pdf)).isEqualTo(2);
        assertThat(text(pdf, 1)).doesNotContain("Rotar a Fabricio Lopez");
        assertThat(text(pdf, 2))
                .contains("Análisis consultivo generado por IA")
                .contains("Reglas automáticas")
                .doesNotContain("IA (Gemini)")
                .contains("CRÍTICO")
                .contains("PRIORIDAD ALTA")
                .contains("Rotar a Fabricio Lopez")
                .contains("Aviso: Análisis generado con reglas automáticas.")
                .contains("30/11/2026 15:00")       // 20:00 UTC = 15:00 en Lima
                .contains(annex.getContentDigest())
                .contains("Página 2 de 2");
    }

    @Test
    void anLlmAnnexIsLabelledGemini() throws Exception {
        ReportAiAnnex annex = ReportAiAnnex.available(8L, ReportAiAnnex.GENERATED_BY_LLM, "gemini-3.5-flash-lite",
                LocalDateTime.of(2026, 11, 30, 20, 0), "Análisis generado por IA (Gemini).", "Resumen.",
                List.of(), List.of(), null);

        assertThat(text(renderer.render(workerReport(), annex), 2))
                .contains("IA (Gemini)")
                .contains("gemini-3.5-flash-lite")
                .contains("Sin hallazgos para este alcance.");
    }

    @Test
    void whenTheAiWasDownTheAnnexSaysSo() throws Exception {
        byte[] pdf = renderer.render(workerReport(), ReportAiAnnex.unavailable(8L));

        assertThat(text(pdf, 2))
                .contains("Análisis con IA no disponible al momento de la emisión")
                .doesNotContain("Reglas automáticas");
    }

    @Test
    void aZoneReportNamesNoWorker() throws Exception {
        ComplianceReport report = new ComplianceReportFactory().forPlantZones(8L, NOVEMBER, 1, 11L,
                List.of(new ZoneStatistics(5L, new BigDecimal("42.5"), new BigDecimal("180"), 120)));

        String text = text(renderer.render(report, ReportAiAnnex.unavailable(8L)), 1);

        assertThat(text)
                .contains("Por zona")
                .contains("Nave 1")
                .contains("42.5")
                .contains("no contiene datos individuales")
                .doesNotContain("Fabricio Lopez");
    }

    @Test
    void percentageColoursFollowTheThresholds() {
        assertThat(PdfReportRenderer.levelColor(new BigDecimal("79.9")))
                .isEqualTo(PdfReportRenderer.levelColor(new BigDecimal("10")));
        assertThat(PdfReportRenderer.levelColor(new BigDecimal("80")))
                .isEqualTo(PdfReportRenderer.levelColor(new BigDecimal("99.99")))
                .isNotEqualTo(PdfReportRenderer.levelColor(new BigDecimal("79.9")));
        // El 100 % ya es excedencia: rojo, igual que la tarjeta de excedencias.
        assertThat(PdfReportRenderer.levelColor(new BigDecimal("100")))
                .isEqualTo(PdfReportRenderer.levelColor(new BigDecimal("150")))
                .isNotEqualTo(PdfReportRenderer.levelColor(new BigDecimal("99.99")))
                .isNotEqualTo(PdfReportRenderer.levelColor(new BigDecimal("79.9")));
    }

    private static DoseSnapshot dose(String value) {
        return DoseSnapshot.of(new BigDecimal(value), "uT*s", "MAGNETIC_TIME_INDEX_V1", new BigDecimal("1000"));
    }

    @Test
    void theWarningCardCountsOnlySessionsBetween80AndBelow100() {
        // 79.9 %, 80 %, 95 %, 99.99 %, 100 %, 120 %: sobre la advertencia sin excedencia, 3.
        List<DoseSnapshot> doses = List.of(dose("799"), dose("800"), dose("950"), dose("999.9"),
                dose("1000"), dose("1200"));

        assertThat(PdfReportRenderer.warningOnlySessions(doses)).isEqualTo(3);
        assertThat(doses.stream().filter(d -> !d.hasMargin()).count()).isEqualTo(2);
    }

    @Test
    void theWarningCardCaptionSaysBetween80And100() throws Exception {
        assertThat(text(renderer.render(workerReport(), null), 1))
                .contains("jornadas entre 80 % y 100 % del límite")
                .doesNotContain("80 % o más del límite");
    }

    @Test
    void actionsOnSessionsStillOpenGoInTheirOwnSubsection() throws Exception {
        MitigationAction open = MitigationAction.propose(8L, MitigationType.RELOCATION,
                MitigationOrigin.LIMIT_EXCEEDED,
                MitigationTrigger.fromEvent("evt-15", TriggerKind.OCCUPATIONAL_LIMIT_EXCEEDED,
                        LocalDateTime.of(2026, 11, 29, 15, 0), "still-open-session"),
                "Occupational limit exceeded");
        open.setId(15L);
        ClosedSessionRecord closed = ClosedSessionRecord.builder()
                .organizationId(8L).sessionId(SESSION).workerId(18L)
                .finalDose(dose("500")).coverage("100.00% (completa)")
                .endedAt(LocalDateTime.of(2026, 11, 20, 22, 0)).finalizedAt(LocalDateTime.of(2026, 11, 20, 22, 5))
                .build();
        ComplianceReport report = new ComplianceReportFactory().forWorker(8L, 18L, NOVEMBER, 1, 11L,
                List.of(open), List.of(closed), List.of());

        String text = text(renderer.render(report, null), 1);

        assertThat(text)
                .contains("Medidas sobre jornadas en curso")
                .contains("Sin cerrar")
                .contains("Medida #15")
                .contains("todavía no ha cerrado")
                .doesNotContain("— — —");
        assertThat(PdfReportRenderer.isOpenSessionAction(report.getEntries().get(0))).isFalse();
        assertThat(PdfReportRenderer.isOpenSessionAction(report.getEntries().get(1))).isTrue();
    }

    @Test
    void theFontIsEmbeddedAndDrawsSymbolsWhileUnknownCharactersAreReplaced() throws Exception {
        assertThat(PdfReportRenderer.printable("≥ 80 % · 12,360 µT·s · Ñandú")).isEqualTo("≥ 80 % · 12,360 µT·s · Ñandú");
        // DejaVu trae los emoticonos básicos (U+1F600…), que se dibujan; no los de transporte
        // (U+1F6A8, la sirena) ni la mayoría de pictogramas, que se sustituyen.
        assertThat(PdfReportRenderer.printable("Bien \uD83D\uDE00")).isEqualTo("Bien \uD83D\uDE00");
        assertThat(PdfReportRenderer.printable("Alerta \uD83D\uDEA8 fin")).isEqualTo("Alerta \uFFFD fin");
        // Un emoji compuesto (familia: tres personas unidas con ZWJ, más selector) deja una sola marca.
        assertThat(PdfReportRenderer.printable("A \uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\uFE0F B")).isEqualTo("A \uFFFD B");
        assertThat(PdfReportRenderer.printable("línea 1\nlínea 2")).isEqualTo("línea 1\nlínea 2");

        ReportAiAnnex annex = ReportAiAnnex.available(8L, ReportAiAnnex.GENERATED_BY_LLM, "gemini-3.5-flash-lite",
                LocalDateTime.of(2026, 11, 30, 20, 0), "Análisis generado por IA (Gemini).",
                "Fabricio Lopez terminó 3 jornadas con ≥ 90 % del límite \uD83D\uDEA8 (máx. 12,360 µT·s).",
                List.of(), List.of(), null);
        byte[] pdf = renderer.render(workerReport(), annex);

        assertThat(text(pdf, 2))
                .contains("≥ 90 % del límite \uFFFD (máx. 12,360 µT·s)")
                .doesNotContain("\uD83D\uDEA8");
        // Fuente embebida (FontFile2), no una de las 14 estándar sin incrustar.
        PdfReader reader = new PdfReader(pdf);
        String raw = new String(pdf, StandardCharsets.ISO_8859_1);
        assertThat(raw).contains("DejaVuSans").contains("/FontFile2").doesNotContain("/Helvetica");
        reader.close();
    }
}
