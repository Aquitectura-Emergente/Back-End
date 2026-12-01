-- Reporte de cumplimiento: fecha real de cada jornada y enlace medida ↔ jornada.
--
-- 1) closed_session_records.ended_at: cuándo TERMINÓ la jornada (UTC). Hasta
--    ahora solo se guardaba finalized_at, que es cuándo Dosimetry la concilió
--    (minutos u horas después; con la semilla, el momento de arrancar), y el
--    reporte fechaba con él todas las filas. Personal Dosimetry publica endedAt
--    en ExposureSessionClosed desde esta versión.
--    Relleno: la proyección se rellena una vez desde personal_exposure_sessions,
--    la tabla de Personal Dosimetry en esta misma base. Es una lectura puntual;
--    la proyección sigue alimentándose solo por eventos.
ALTER TABLE closed_session_records ADD COLUMN ended_at DATETIME(6) NULL;

UPDATE closed_session_records c
    JOIN personal_exposure_sessions s
      ON s.id = c.session_id AND s.organization_id = c.organization_id
   SET c.ended_at = s.ended_at
 WHERE c.ended_at IS NULL AND s.ended_at IS NOT NULL;

-- 2) mitigation_actions.source_session_id: la jornada en la que ocurrió el hecho
--    que disparó la medida. El reporte enlazaba la medida con TODAS las jornadas
--    cerradas el mismo día en que se creó la medida.
--    Relleno: las medidas por excedencia guardaban la jornada en la
--    justificación ("Occupational limit exceeded on session <id>", 39 caracteres
--    antes del id). Las rotaciones antiguas no la conocían: quedan en NULL y el
--    reporte las muestra como entrada propia, sin colgarlas de una jornada.
ALTER TABLE mitigation_actions ADD COLUMN source_session_id VARCHAR(64) NULL;

UPDATE mitigation_actions
   SET source_session_id = TRIM(SUBSTRING(justification, 40))
 WHERE source_session_id IS NULL
   AND origin = 'LIMIT_EXCEEDED'
   AND justification LIKE 'Occupational limit exceeded on session %';
