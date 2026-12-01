-- ─────────────────────────────────────────────────────────────────────────────
-- V33: dose_percentage pasa de DECIMAL(6,2) a DECIMAL(10,2).
--
-- Con 6,2 el máximo era 9999,99 %. Una jornada muy por encima del límite (por
-- ejemplo 96 935 uT*s sobre 800, un 12 117 %) no cabía: el cierre de la jornada
-- fallaba al guardar closed_session_records y el evento quedaba reintentándose.
--
-- MODIFY es sintaxis de MySQL; en PostgreSQL sería ALTER COLUMN ... TYPE.
-- ─────────────────────────────────────────────────────────────────────────────
ALTER TABLE closed_session_records MODIFY dose_percentage DECIMAL(10,2) NULL;
ALTER TABLE report_entries         MODIFY dose_percentage DECIMAL(10,2) NULL;
ALTER TABLE affected_workers       MODIFY dose_percentage DECIMAL(10,2) NULL;
