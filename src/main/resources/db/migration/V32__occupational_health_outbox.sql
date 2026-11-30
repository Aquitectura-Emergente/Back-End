-- ─────────────────────────────────────────────────────────────────────────────
-- V32: outbox de Occupational Health (2026-11-29, AI Forecasting como microservicio).
--
-- Hasta ahora ShiftUpdated llegaba a AI Forecasting por un listener en el mismo
-- proceso, sin reintento. Con AI Forecasting en otro servicio, el hecho se escribe
-- aquí EN LA MISMA TRANSACCIÓN que el cambio de turno (BEFORE_COMMIT) y un relay
-- lo entrega por HTTP a /api/v1/ai-forecasting/inbox/shift-updated.
--
-- Ojo: la V32 estaba reservada en CLAUDE.md para ensanchar dose_percentage; ese
-- cambio pasa a la V33.
--
-- SQL portable (sin AUTO_INCREMENT ni ENUM) para el paso futuro a PostgreSQL.
-- ─────────────────────────────────────────────────────────────────────────────
CREATE TABLE occupational_health_outbox (
    id              VARCHAR(36)  NOT NULL,
    organization_id BIGINT       NOT NULL,
    event_type      VARCHAR(64)  NOT NULL,
    payload         TEXT         NOT NULL,
    occurred_at     DATETIME(6)  NOT NULL,
    published_at    DATETIME(6)  NULL,
    attempts        INT          NOT NULL DEFAULT 0,
    last_error      VARCHAR(500) NULL,
    CONSTRAINT pk_oh_outbox PRIMARY KEY (id)
);

CREATE INDEX ix_oh_outbox_pending ON occupational_health_outbox (published_at, occurred_at);
