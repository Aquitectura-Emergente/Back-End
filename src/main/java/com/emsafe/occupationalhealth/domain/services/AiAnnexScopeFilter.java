package com.emsafe.occupationalhealth.domain.services;

import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex;
import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex.AnnexFinding;
import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex.AnnexRecommendation;
import com.emsafe.occupationalhealth.domain.model.ReportScope;
import com.emsafe.occupationalhealth.domain.services.PeriodInsightsPort.Finding;
import com.emsafe.occupationalhealth.domain.services.PeriodInsightsPort.Recommendation;
import com.emsafe.occupationalhealth.domain.services.PeriodInsightsPort.Snapshot;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recorta el análisis de toda la organización al alcance del reporte (RF32, RNF11).
 *
 * <ul>
 *   <li><b>Por trabajador:</b> el resumen y la calidad de datos del período, más solo los
 *       hallazgos y recomendaciones que lo mencionan (por nombre, "operario #id" o, en las
 *       recomendaciones, por estar entre los afectados). En todo lo que queda, cualquier otro
 *       operario se sustituye por «[otro operario]».</li>
 *   <li><b>Por zona:</b> ningún dato individual. Se descartan los hallazgos y recomendaciones que
 *       mencionan o afectan a algún operario, y en el resumen y la calidad de datos cada operario
 *       se sustituye por «[operario]».</li>
 * </ul>
 *
 * <p>Los textos de AI Forecasting nombran a los operarios con el nombre de IAM o, si no lo conoce,
 * "operario #id": son las dos formas que se buscan. Clase pura, sin Spring.</p>
 */
public final class AiAnnexScopeFilter {

    static final String OTHER_WORKER = "[otro operario]";
    static final String ANY_WORKER = "[operario]";
    private static final Pattern WORKER_REF = Pattern.compile("(?i)operario #(\\d+)\\b");

    private AiAnnexScopeFilter() {
    }

    /**
     * @param workerNames nombres de los operarios de la organización (id → nombre)
     * @param subjectWorkerId el trabajador del reporte; nulo en un reporte por zona
     */
    public static ReportAiAnnex compose(Long organizationId, ReportScope scope, Long subjectWorkerId,
                                        Snapshot insights, Map<Long, String> workerNames) {
        boolean worker = scope == ReportScope.WORKER;
        Long subject = worker ? subjectWorkerId : null;
        String subjectName = subject == null ? null : workerNames.get(subject);

        List<AnnexFinding> findings = insights.findings() == null ? List.of() : insights.findings().stream()
                .filter(f -> worker ? mentions(f.text(), subject, subjectName)
                        : !mentionsAnyWorker(f.text(), workerNames))
                .map(f -> new AnnexFinding(redact(f.text(), subject, workerNames), f.level()))
                .toList();

        List<AnnexRecommendation> recommendations = insights.recommendations() == null ? List.of()
                : insights.recommendations().stream()
                .filter(r -> worker ? concerns(r, subject, subjectName) : !concernsAnyWorker(r, workerNames))
                .map(r -> new AnnexRecommendation(redact(r.action(), subject, workerNames),
                        redact(r.reason(), subject, workerNames), r.priority()))
                .toList();

        LocalDateTime generatedAt = insights.generatedAt() == null ? null
                : LocalDateTime.ofInstant(insights.generatedAt(), ZoneOffset.UTC);
        return ReportAiAnnex.available(organizationId, insights.generatedBy(), insights.model(), generatedAt,
                insights.disclaimer(), redact(insights.summary(), subject, workerNames),
                findings, recommendations, redact(insights.dataQuality(), subject, workerNames));
    }

    // ─── Menciones ───────────────────────────────────────────────────────────

    static boolean mentions(String text, Long workerId, String name) {
        if (text == null || workerId == null) return false;
        if (name != null && !name.isBlank() && namePattern(name).matcher(text).find()) {
            return true;
        }
        Matcher m = WORKER_REF.matcher(text);
        while (m.find()) {
            if (m.group(1).equals(String.valueOf(workerId))) return true;
        }
        return false;
    }

    private static boolean mentionsAnyWorker(String text, Map<Long, String> workerNames) {
        if (text == null) return false;
        if (WORKER_REF.matcher(text).find()) return true;
        return workerNames.entrySet().stream().anyMatch(e -> mentions(text, e.getKey(), e.getValue()));
    }

    private static boolean concerns(Recommendation r, Long workerId, String name) {
        return (r.workerIds() != null && r.workerIds().contains(workerId))
                || mentions(r.action(), workerId, name) || mentions(r.reason(), workerId, name);
    }

    private static boolean concernsAnyWorker(Recommendation r, Map<Long, String> workerNames) {
        return (r.workerIds() != null && !r.workerIds().isEmpty())
                || mentionsAnyWorker(r.action(), workerNames) || mentionsAnyWorker(r.reason(), workerNames);
    }

    /** El nombre como palabra completa: "Ana" no está dentro de "semana". */
    private static Pattern namePattern(String name) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(name.trim()) + "(?![\\p{L}\\p{N}])",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    // ─── Sustitución ─────────────────────────────────────────────────────────

    /**
     * Sustituye a todo operario que no sea {@code keep} (nulo: a todos). Los nombres más largos van
     * primero, para que "Ana" no rompa "Ana Torres".
     */
    static String redact(String text, Long keep, Map<Long, String> workerNames) {
        if (text == null) return null;
        String placeholder = keep == null ? ANY_WORKER : OTHER_WORKER;
        String result = text;
        List<Map.Entry<Long, String>> others = workerNames.entrySet().stream()
                .filter(e -> !e.getKey().equals(keep))
                .filter(e -> e.getValue() != null && !e.getValue().isBlank())
                .sorted(Comparator.comparingInt((Map.Entry<Long, String> e) -> e.getValue().length()).reversed())
                .toList();
        for (Map.Entry<Long, String> other : others) {
            result = namePattern(other.getValue())
                    .matcher(result).replaceAll(Matcher.quoteReplacement(placeholder));
        }
        Matcher m = WORKER_REF.matcher(result);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            boolean isKept = keep != null && m.group(1).equals(String.valueOf(keep));
            m.appendReplacement(sb, Matcher.quoteReplacement(isKept ? m.group() : placeholder));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
