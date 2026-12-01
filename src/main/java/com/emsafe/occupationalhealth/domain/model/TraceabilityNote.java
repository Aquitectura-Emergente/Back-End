package com.emsafe.occupationalhealth.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Marca un tramo del reporte sincronizado de forma diferida o con cobertura
 * incompleta (informe §5.6.1, regla 8).
 *
 * No invalida la cifra: la acompaña. Quien audite el reporte ve qué partes
 * vienen de datos que llegaron tarde o incompletos, en vez de tener que
 * suponerlo.
 */
@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TraceabilityNote {

    public static final String INCOMPLETE_COVERAGE = "Cobertura incompleta informada por dosimetría";
    public static final String DEFERRED_SYNC = "Lectura sincronizada de forma diferida";

    /**
     * Las causas que se guardaban en inglés hasta el 2026-12-01. Los reportes ya
     * emitidos son inmutables (regla 7) y su digest incluye ese texto, así que no
     * se reescriben: el PDF las traduce al dibujarlas con {@link #displayCause()}.
     */
    private static final java.util.Map<String, String> LEGACY_CAUSES = java.util.Map.of(
            "Incomplete coverage reported by dosimetry", INCOMPLETE_COVERAGE,
            "Reading synchronized after the fact", DEFERRED_SYNC);

    @Embedded
    private ShiftInterval interval;

    @Column(nullable = false, length = 300)
    private String cause;

    public static TraceabilityNote of(LocalDateTime from, LocalDateTime to, String cause) {
        if (cause == null || cause.isBlank()) {
            throw new MitigationRuleException("A traceability note requires a cause");
        }
        ShiftInterval span = ShiftInterval.openAt(from);
        if (to != null) {
            span = span.closedAt(to);
        }
        return new TraceabilityNote(span, cause.trim());
    }

    /** Nota de cobertura incompleta sobre una jornada ya cerrada: «… dosimetría: 98.50% del turno». */
    public static TraceabilityNote forIncompleteCoverage(ClosedSessionRecord session) {
        String figure = session.coverageFigure();
        String cause = (figure == null || figure.isBlank() || "PARTIAL".equalsIgnoreCase(figure))
                ? INCOMPLETE_COVERAGE
                : INCOMPLETE_COVERAGE + ": " + figure + " del turno";
        return of(session.shiftEnd(), null, cause);
    }

    /** La causa en español, también la de las notas guardadas en inglés antes de la traducción. */
    public String displayCause() {
        if (cause == null) return null;
        for (var legacy : LEGACY_CAUSES.entrySet()) {
            if (cause.startsWith(legacy.getKey())) {
                return legacy.getValue() + cause.substring(legacy.getKey().length());
            }
        }
        return cause;
    }
}
