-- liquibase formatted sql

-- ═══════════════════════════════════════════════════════════════
--  003 — Outbox Events (Transactional Outbox Pattern)
--  Ensures exactly-once delivery from DB → Kafka via Outbox Relay
--
--  Performance design:
--    • Partial index on status='PENDING' — only indexes active events
--    • FOR UPDATE SKIP LOCKED — zero-contention parallel polling
--    • Aggressive autovacuum — prevents dead tuple bloat
-- ═══════════════════════════════════════════════════════════════

-- changeset finops-team:003-create-outbox
CREATE TABLE outbox_events (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    aggregate_type  VARCHAR(100) NOT NULL,
    aggregate_id    UUID         NOT NULL,
    event_type      VARCHAR(100) NOT NULL,
    payload         JSONB        NOT NULL,
    status          VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    sent_at         TIMESTAMP WITH TIME ZONE,
    retry_count     INTEGER      DEFAULT 0,
    last_error      TEXT
);

COMMENT ON TABLE outbox_events IS 'Transactional outbox — polled by Outbox Relay using FOR UPDATE SKIP LOCKED';
COMMENT ON COLUMN outbox_events.aggregate_type IS 'Domain aggregate e.g. ReconciliationBatch, Transaction';
COMMENT ON COLUMN outbox_events.event_type IS 'Domain event e.g. BATCH_COMPLETED, MATCH_FOUND, DISCREPANCY_DETECTED';
COMMENT ON COLUMN outbox_events.status IS 'PENDING → SENT → FAILED (only PENDING rows are polled)';

-- ═══════════════════════════════════════════════════════════════
--  PARTIAL INDEX — The architectural masterstroke
--
--  Standard full index on 10M rows → hundreds of MB, indexes 99.99% irrelevant rows
--  Partial index on PENDING only → few KB, always memory-resident
--
--  Query pattern used by Outbox Relay:
--    SELECT * FROM outbox_events
--    WHERE status = 'PENDING'
--    ORDER BY created_at ASC
--    LIMIT 100
--    FOR UPDATE SKIP LOCKED;
-- ═══════════════════════════════════════════════════════════════
CREATE INDEX idx_outbox_pending
    ON outbox_events(created_at ASC)
    WHERE status = 'PENDING';

-- changeset finops-team:003-outbox-autovacuum
-- Aggressive autovacuum settings for the outbox table
-- Prevents dead tuple bloat from continuous UPDATE status cycles
-- Without this, query planner may abandon the partial index for sequential scans
ALTER TABLE outbox_events SET (
    autovacuum_vacuum_scale_factor = 0.01,
    autovacuum_analyze_scale_factor = 0.02,
    autovacuum_vacuum_cost_delay = 5
);

COMMENT ON TABLE outbox_events IS 'Transactional outbox with aggressive autovacuum — polled via FOR UPDATE SKIP LOCKED';

-- rollback ALTER TABLE outbox_events RESET (autovacuum_vacuum_scale_factor, autovacuum_analyze_scale_factor, autovacuum_vacuum_cost_delay);
-- rollback DROP TABLE IF EXISTS outbox_events CASCADE;
