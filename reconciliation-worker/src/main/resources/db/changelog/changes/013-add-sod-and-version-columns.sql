--liquibase formatted sql
--changeset finops:013-add-sod-and-version-columns

-- ═══════════════════════════════════════════════════════════════
--  Phase 1: Maker/Checker — SoD + Optimistic Locking
--  Adds uploaded_by for four-eyes traceability and
--  version for @Version optimistic locking (TOCTOU prevention).
-- ═══════════════════════════════════════════════════════════════

-- Who uploaded this batch — Keycloak subject ID
-- Required for SoD validation (uploader != reviewer)
ALTER TABLE transactions ADD COLUMN IF NOT EXISTS uploaded_by VARCHAR(100);

-- Optimistic locking version counter (Report 1 — TOCTOU race condition)
-- Hibernate @Version uses this to detect concurrent modifications.
-- If two checkers try to approve the same transaction simultaneously,
-- the second will get StaleObjectStateException instead of silently overwriting.
ALTER TABLE transactions ADD COLUMN IF NOT EXISTS version INTEGER DEFAULT 0 NOT NULL;

-- Backfill: set uploaded_by to the batch creator where available
UPDATE transactions t
SET uploaded_by = b.uploaded_by
FROM reconciliation_batches b
WHERE t.batch_id = b.id
  AND t.uploaded_by IS NULL
  AND b.uploaded_by IS NOT NULL;

COMMENT ON COLUMN transactions.uploaded_by IS 'Keycloak subject ID of the batch uploader — SoD four-eyes validation (Phase 1)';
COMMENT ON COLUMN transactions.version IS 'JPA @Version optimistic lock counter — prevents TOCTOU race conditions (Phase 1)';
