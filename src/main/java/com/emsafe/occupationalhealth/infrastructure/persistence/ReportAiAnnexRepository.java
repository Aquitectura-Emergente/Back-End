package com.emsafe.occupationalhealth.infrastructure.persistence;

import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.Optional;

public interface ReportAiAnnexRepository extends JpaRepository<ReportAiAnnex, Long> {

    /** Vacío para los reportes emitidos antes del anexo (2026-12-01): no tienen. */
    Optional<ReportAiAnnex> findByReportId(Long reportId);

    /** Para RetentionJob: los anexos se borran con su reporte, antes que él (clave ajena). */
    @Modifying
    @Query("DELETE FROM ReportAiAnnex a WHERE a.reportId IN :reportIds")
    int deleteByReportIds(@Param("reportIds") Collection<Long> reportIds);
}
