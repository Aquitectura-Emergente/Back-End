package com.emsafe.occupationalhealth.domain.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Copia local de una jornada de exposición ya consolidada por Personal
 * Dosimetry (informe §5.6.1, entidad de proyección).
 *
 * Existe para que generar un reporte no tenga que consultar a Dosimetry por
 * cada entrada. No es fuente de verdad: se reconstruye desde los eventos
 * ExposureSessionClosed, y si se pierde se vuelve a poblar reprocesándolos.
 *
 * `coverage` viaja tal como lo manda Dosimetry («98.50% (incompleta)»); solo se
 * interpreta para saber si está completa, y así marcar con una
 * TraceabilityNote las entradas con cobertura incompleta.
 *
 * Las fechas (`endedAt`, `finalizedAt`) se guardan en UTC, como las publica el
 * relay de Dosimetry. La fecha de la jornada que ve el SSO es la de Lima.
 */
@Entity
@Table(name = "closed_session_records")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ClosedSessionRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "organization_id", nullable = false)
    private Long organizationId;

    @Column(name = "session_id", nullable = false, length = 64)
    private String sessionId;

    @Column(name = "worker_id", nullable = false)
    private Long workerId;

    /**
     * La dosis final de la jornada. Se reutiliza DoseSnapshot con la columna
     * renombrada: el informe llama a este campo final_dose, pero el contenido
     * —valor, unidad, método y límite— es exactamente el mismo value object.
     */
    @Embedded
    @AttributeOverride(name = "value", column = @Column(name = "final_dose", precision = 12, scale = 4))
    private DoseSnapshot finalDose;

    @Column(length = 30)
    private String coverage;

    /**
     * Cuándo se consolidó la jornada en Dosimetry: tras la conciliación, que
     * puede llegar minutos u horas después del fin real (o días, si se
     * reprocesa). No sirve para fechar la jornada.
     */
    @Column(name = "finalized_at", nullable = false)
    private LocalDateTime finalizedAt;

    /**
     * Cuándo terminó la jornada (fin declarado por el operario o el Edge), en
     * UTC. Nulo en los registros anteriores a V34 que no pudieron rellenarse;
     * entonces se usa {@link #finalizedAt}.
     */
    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    // ─── Comportamiento ───────────────────────────────────────────────────────

    /**
     * Cobertura incompleta: la entrada del reporte llevará una nota de trazabilidad.
     *
     * <p>Dosimetry la publica como «100.00% (completa)» o «98.50% (incompleta)»;
     * los registros antiguos y la semilla de salud ocupacional usan COMPLETE o
     * PARTIAL. Sin dato no se marca nada: no hay nada que advertir.</p>
     */
    public boolean hasIncompleteCoverage() {
        if (coverage == null || coverage.isBlank()) return false;
        String value = coverage.trim().toLowerCase(java.util.Locale.ROOT);
        return !(value.equals("complete") || value.endsWith("(completa)"));
    }

    /** La cobertura sin el sufijo «(completa)/(incompleta)», para mostrarla: «98.50%». */
    public String coverageFigure() {
        if (coverage == null) return null;
        int paren = coverage.indexOf(" (");
        return (paren > 0 ? coverage.substring(0, paren) : coverage).trim();
    }

    /** El fin de la jornada en UTC: {@link #endedAt}, o {@link #finalizedAt} si no se conoce. */
    public LocalDateTime shiftEnd() {
        return endedAt != null ? endedAt : finalizedAt;
    }

    /** La fecha de la jornada en Lima, que es la que lleva la fila del reporte. */
    public LocalDate shiftDate() {
        LocalDateTime end = shiftEnd();
        return end == null ? null
                : end.atOffset(ZoneOffset.UTC).atZoneSameInstant(ReportPeriod.REPORT_ZONE).toLocalDate();
    }

    /** Superó el límite aplicable: alimenta el recuento de excedencias del reporte. */
    public boolean exceededLimit() {
        return finalDose != null && !finalDose.hasMargin();
    }
}
