-- liquibase formatted sql

-- ═══════════════════════════════════════════════════════════════
--  006 — Outbox Index Alignment (T7-4)
--
--  After Change 19 (Three-Phase Relay):
--    • Events are now PHYSICALLY DELETED after Kafka publish
--    • No rows will ever have status = 'SENT' in the live table
--    • New IN_PROGRESS status used during the claim phase
--
--  This migration:
--    1. Drops the dead idx_outbox_sent index (no SENT rows exist)
--    2. Adds idx_outbox_in_progress for crash recovery
--       (find orphaned claims from relayers that crashed mid-publish)
-- ═══════════════════════════════════════════════════════════════

-- changeset finops-team:006-drop-dead-sent-index
-- With physical DELETE, no events will ever be in SENT status.
-- This index was consuming space and slowing INSERT/DELETE operations for zero benefit.
DROP INDEX IF EXISTS idx_outbox_sent;

-- changeset finops-team:006-outbox-in-progress-index
-- Partial index for crash recovery: find claims from relayers that crashed
-- before completing Kafka publish. A periodic cleanup job can reset these
-- to PENDING status if their age exceeds a configurable timeout.
CREATE INDEX idx_outbox_in_progress
    ON outbox_events(created_at ASC)
    WHERE status = 'IN_PROGRESS';

-- rollback DROP INDEX IF EXISTS idx_outbox_in_progress;
-- rollback CREATE INDEX idx_outbox_sent ON outbox_events(sent_at) WHERE status = 'SENT';
