-- liquibase formatted sql

-- ═══════════════════════════════════════════════════════════════
--  004 — Outbox Performance Optimizations
--  Hot/Cold index strategy and aggregate lookup index.
--
--  The partial index from 003 covers PENDING events.
--  This migration adds:
--    • Compound index for aggregate lookups (debugging/tracing)
--    • Index on sent_at for cold event archival queries
-- ═══════════════════════════════════════════════════════════════

-- changeset finops-team:004-outbox-aggregate-index
-- Index for tracing: "show me all outbox events for batch X"
CREATE INDEX idx_outbox_aggregate
    ON outbox_events(aggregate_type, aggregate_id);

-- changeset finops-team:004-outbox-sent-index
-- Index for archival/cleanup queries on completed events
CREATE INDEX idx_outbox_sent
    ON outbox_events(sent_at)
    WHERE status = 'SENT';

-- changeset finops-team:004-outbox-failed-index
-- Partial index for failed events — dashboard/alerting queries
CREATE INDEX idx_outbox_failed
    ON outbox_events(created_at DESC)
    WHERE status = 'FAILED';

-- rollback DROP INDEX IF EXISTS idx_outbox_failed;
-- rollback DROP INDEX IF EXISTS idx_outbox_sent;
-- rollback DROP INDEX IF EXISTS idx_outbox_aggregate;
