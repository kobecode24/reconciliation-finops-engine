-- liquibase formatted sql

-- ═══════════════════════════════════════════════════════════════
--  001 — Audit Log (Insert-Only / Immutable)
--  Captures full state transitions for compliance & forensics
--  NO UPDATE or DELETE operations permitted on this table
--
--  Design:
--    • INSERT-only — immutability enforced by application layer
--    • JSONB previous_state/new_state — full state capture
--    • GIN indexes on JSONB for flexible forensic querying
--    • Timestamp indexing for time-range compliance reports
-- ═══════════════════════════════════════════════════════════════

-- changeset finops-team:001-create-audit-log
CREATE TABLE audit_log (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_type      VARCHAR(100) NOT NULL,
    entity_type     VARCHAR(100) NOT NULL,
    entity_id       UUID         NOT NULL,
    action          VARCHAR(50)  NOT NULL,
    actor           VARCHAR(255) NOT NULL,
    previous_state  JSONB,
    new_state       JSONB,
    metadata        JSONB,
    ip_address      VARCHAR(45),
    trace_id        VARCHAR(64),
    span_id         VARCHAR(32),
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

COMMENT ON TABLE audit_log IS 'Immutable audit trail — INSERT-ONLY, no UPDATE/DELETE permitted';
COMMENT ON COLUMN audit_log.action IS 'CREATE, UPDATE, DELETE, MATCH, REJECT, MANUAL_OVERRIDE';
COMMENT ON COLUMN audit_log.actor IS 'Keycloak subject (JWT sub claim) who performed the action';
COMMENT ON COLUMN audit_log.previous_state IS 'Complete entity state BEFORE the action (JSONB snapshot)';
COMMENT ON COLUMN audit_log.new_state IS 'Complete entity state AFTER the action (JSONB snapshot)';
COMMENT ON COLUMN audit_log.metadata IS 'Additional context: request headers, correlation ID, batch context';
COMMENT ON COLUMN audit_log.trace_id IS 'OpenTelemetry trace ID for distributed trace correlation';

-- B-tree indexes for common query patterns
CREATE INDEX idx_audit_log_entity ON audit_log(entity_type, entity_id);
CREATE INDEX idx_audit_log_created_at ON audit_log(created_at DESC);
CREATE INDEX idx_audit_log_actor ON audit_log(actor);
CREATE INDEX idx_audit_log_event_type ON audit_log(event_type);

-- GIN index on metadata JSONB for flexible forensic queries
-- Uses jsonb_path_ops for efficient containment queries (@>)
CREATE INDEX idx_audit_log_metadata ON audit_log USING GIN (metadata jsonb_path_ops);

-- rollback DROP TABLE IF EXISTS audit_log CASCADE;
