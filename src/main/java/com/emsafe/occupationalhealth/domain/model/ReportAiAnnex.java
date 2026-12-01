package com.emsafe.occupationalhealth.domain.model;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Anexo consultivo de un reporte de cumplimiento: el "Análisis con IA" del período que generó
 * AI Forecasting en el momento de emitir el reporte, ya recortado al alcance del reporte.
 *
 * <p><b>No es parte de las cifras oficiales.</b> Vive en su propia tabla y no entra en el digest
 * del reporte: el digest certifica las mediciones, que no cambian, y el anexo es una lectura
 * consultiva generada por un tercero (Gemini o reglas automáticas). Tiene su propia huella
 * SHA-256 ({@link #getContentDigest()}) para demostrar que el texto no se modificó después de
 * la emisión.</p>
 *
 * <p>Se guarda el texto exacto: cada exportación del PDF muestra lo mismo sin volver a llamar a
 * AI Forecasting. Si AI Forecasting no respondió, se guarda igual con estado UNAVAILABLE y la
 * nota {@link #UNAVAILABLE_NOTE}, para que el reporte deje constancia de ello.</p>
 *
 * <p>Inmutable: sin setters. La única mutación es {@link #attachTo}, una sola vez, al guardar el
 * reporte al que pertenece.</p>
 */
@Entity
@Table(name = "compliance_report_ai_annexes")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReportAiAnnex {

    public static final String UNAVAILABLE_NOTE = "Análisis con IA no disponible al momento de la emisión";

    public enum Status { AVAILABLE, UNAVAILABLE }

    /** Origen del texto, como lo informa AI Forecasting. */
    public static final String GENERATED_BY_LLM = "LLM";
    public static final String GENERATED_BY_FALLBACK = "FALLBACK";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "organization_id", nullable = false)
    private Long organizationId;

    @Column(name = "compliance_report_id", nullable = false, unique = true)
    private Long reportId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    /** LLM (Gemini) o FALLBACK (reglas automáticas). Nulo si no hubo análisis. */
    @Column(name = "generated_by", length = 20)
    private String generatedBy;

    @Column(length = 100)
    private String model;

    /** Cuándo lo generó AI Forecasting, en UTC (puede ser anterior al reporte: caché de 10 min). */
    @Column(name = "generated_at")
    private LocalDateTime generatedAt;

    @Column(length = 500)
    private String disclaimer;

    @Column(columnDefinition = "TEXT")
    private String summary;

    @Convert(converter = AnnexJson.FindingsConverter.class)
    @Column(name = "findings_json", columnDefinition = "TEXT")
    private List<AnnexFinding> findings = new ArrayList<>();

    @Convert(converter = AnnexJson.RecommendationsConverter.class)
    @Column(name = "recommendations_json", columnDefinition = "TEXT")
    private List<AnnexRecommendation> recommendations = new ArrayList<>();

    @Column(name = "data_quality", columnDefinition = "TEXT")
    private String dataQuality;

    /** Con estado UNAVAILABLE, {@link #UNAVAILABLE_NOTE}. */
    @Column(length = 300)
    private String note;

    @Column(name = "content_digest_algorithm", nullable = false, length = 20)
    private String contentDigestAlgorithm;

    @Column(name = "content_digest", nullable = false, length = 128)
    private String contentDigest;

    @Column(name = "recorded_at", nullable = false)
    private LocalDateTime recordedAt;

    /** Un hallazgo. {@code level}: INFO, ATENCION o CRITICO. */
    public record AnnexFinding(String text, String level) {
    }

    /** Una recomendación. {@code priority}: ALTA, MEDIA o BAJA. */
    public record AnnexRecommendation(String action, String reason, String priority) {
    }

    public static ReportAiAnnex available(Long organizationId, String generatedBy, String model,
                                          LocalDateTime generatedAt, String disclaimer, String summary,
                                          List<AnnexFinding> findings,
                                          List<AnnexRecommendation> recommendations,
                                          String dataQuality) {
        ReportAiAnnex annex = new ReportAiAnnex();
        annex.organizationId = organizationId;
        annex.status = Status.AVAILABLE;
        annex.generatedBy = generatedBy;
        annex.model = GENERATED_BY_LLM.equals(generatedBy) ? model : null;
        // DATETIME(6) guarda microsegundos: con nanos, la huella no coincidiría al releerlo.
        annex.generatedAt = generatedAt == null ? null : generatedAt.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        annex.disclaimer = disclaimer;
        annex.summary = summary;
        annex.findings = new ArrayList<>(findings == null ? List.of() : findings);
        annex.recommendations = new ArrayList<>(recommendations == null ? List.of() : recommendations);
        annex.dataQuality = dataQuality;
        return annex.sealed();
    }

    public static ReportAiAnnex unavailable(Long organizationId) {
        ReportAiAnnex annex = new ReportAiAnnex();
        annex.organizationId = organizationId;
        annex.status = Status.UNAVAILABLE;
        annex.note = UNAVAILABLE_NOTE;
        return annex.sealed();
    }

    /** Liga el anexo a su reporte. Solo una vez: un anexo no cambia de reporte. */
    public void attachTo(ComplianceReport report) {
        if (reportId != null) {
            throw new MitigationRuleException("The AI annex already belongs to report " + reportId);
        }
        if (!report.getOrganizationId().equals(organizationId)) {
            throw new MitigationRuleException("The AI annex belongs to another organization");
        }
        this.reportId = report.getId();
    }

    public boolean isAvailable() {
        return status == Status.AVAILABLE;
    }

    /** Lo generó Gemini (y no las reglas automáticas). */
    public boolean isLlm() {
        return GENERATED_BY_LLM.equals(generatedBy);
    }

    /** Recalcula la huella del texto guardado y la compara con la sellada. */
    public boolean verifyContent() {
        return contentDigest != null && EvidenceDigest.of(canonicalContent()).getValue().equals(contentDigest);
    }

    private ReportAiAnnex sealed() {
        EvidenceDigest digest = EvidenceDigest.of(canonicalContent());
        this.contentDigestAlgorithm = digest.getAlgorithm();
        this.contentDigest = digest.getValue();
        this.recordedAt = LocalDateTime.now();
        return this;
    }

    /**
     * El texto del que sale la huella del anexo: todo lo que se muestra, en orden fijo. No incluye
     * el reporte: el anexo se puede verificar solo, y el digest de las cifras no depende de él.
     */
    String canonicalContent() {
        StringBuilder sb = new StringBuilder();
        sb.append(organizationId).append('|').append(status).append('|')
                .append(generatedBy).append('|').append(model).append('|')
                .append(generatedAt).append('|').append(disclaimer).append('|')
                .append(note).append('\n')
                .append(summary).append('\n');
        findings.forEach(f -> sb.append("H|").append(f.level()).append('|').append(f.text()).append('\n'));
        recommendations.forEach(r -> sb.append("R|").append(r.priority()).append('|')
                .append(r.action()).append('|').append(r.reason()).append('\n'));
        sb.append(dataQuality);
        return sb.toString();
    }
}
