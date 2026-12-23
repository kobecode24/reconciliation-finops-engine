--liquibase formatted sql
--changeset finops:018-backfill-uploaded-by

-- ═══════════════════════════════════════════════════════════════
--  Ingestion did not write transactions.uploaded_by, so the
--  fail-closed four-eyes check rejected every review. New rows get
--  it from the batch; this fills the rows ingested before the fix.
-- ═══════════════════════════════════════════════════════════════

UPDATE transactions t
SET uploaded_by = b.uploaded_by
FROM reconciliation_batches b
WHERE t.batch_id = b.id
  AND t.uploaded_by IS NULL
  AND b.uploaded_by IS NOT NULL;

--rollback SELECT 1;
