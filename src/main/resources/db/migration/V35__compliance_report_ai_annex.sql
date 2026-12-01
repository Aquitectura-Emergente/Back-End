-- Anexo consultivo de IA de cada reporte de cumplimiento.
--
-- Al emitir un reporte, Occupational Health pide a AI Forecasting el análisis
-- del período (POST /analytics/organizations/{id}/insights, sin refresh) y
-- guarda aquí el texto ya recortado al alcance del reporte, para que cada
-- exportación muestre exactamente lo mismo sin volver a llamar a la IA.
--
--  - Una fila por reporte (UNIQUE), también cuando la IA no respondió:
--    status = 'UNAVAILABLE' y note = "Análisis con IA no disponible al momento
--    de la emisión".
--  - NO forma parte del digest de las cifras oficiales (compliance_reports.
--    evidence_digest_*). Tiene su propia huella (content_digest), calculada
--    sobre todo el texto guardado.
--  - Hallazgos y recomendaciones van como JSON en TEXT: se escriben una vez y
--    se leen enteros; nunca se consultan por separado.
--  - Los reportes anteriores a esta versión no tienen fila: su PDF no muestra
--    el anexo.
CREATE TABLE compliance_report_ai_annexes (
    id                       BIGINT       NOT NULL AUTO_INCREMENT,
    organization_id          BIGINT       NOT NULL,
    compliance_report_id     BIGINT       NOT NULL,
    status                   VARCHAR(20)  NOT NULL,
    generated_by             VARCHAR(20)  NULL,
    model                    VARCHAR(100) NULL,
    generated_at             DATETIME(6)  NULL,
    disclaimer               VARCHAR(500) NULL,
    summary                  TEXT         NULL,
    findings_json            TEXT         NULL,
    recommendations_json     TEXT         NULL,
    data_quality             TEXT         NULL,
    note                     VARCHAR(300) NULL,
    content_digest_algorithm VARCHAR(20)  NOT NULL,
    content_digest           VARCHAR(128) NOT NULL,
    recorded_at              DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_compliance_report_ai_annexes_report
        FOREIGN KEY (compliance_report_id) REFERENCES compliance_reports (id),
    CONSTRAINT ck_compliance_report_ai_annexes_status
        CHECK (status IN ('AVAILABLE', 'UNAVAILABLE')),
    UNIQUE KEY uq_compliance_report_ai_annexes_report (compliance_report_id)
) ENGINE = InnoDB;
