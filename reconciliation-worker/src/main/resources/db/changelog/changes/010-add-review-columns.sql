--liquibase formatted sql
--changeset finops:010-add-review-columns

-- ═══════════════════════════════════════════════════════════════
--  HITL Review Columns — SOX 404 Compliance
--  Adds review rationale and rejection reason for audit trail.
--  NOTE: approved_at and approved_by already exist from 009.
-- ═══════════════════════════════════════════════════════════════

ALTER TABLE transactions ADD COLUMN IF NOT EXISTS review_rationale TEXT;
ALTER TABLE transactions ADD COLUMN IF NOT EXISTS rejection_reason TEXT;

-- Partial index for APPROVED transactions (audit reporting)
CREATE INDEX IF NOT EXISTS idx_transactions_approved
    ON transactions (match_status) WHERE match_status = 'APPROVED';

-- Partial index for REJECTED transactions (dispute tracking)
CREATE INDEX IF NOT EXISTS idx_transactions_rejected
    ON transactions (match_status) WHERE match_status = 'REJECTED';

COMMENT ON COLUMN transactions.review_rationale IS 'Human analyst rationale for approving/rejecting AI match (SOX audit trail)';
COMMENT ON COLUMN transactions.rejection_reason IS 'Reason for rejection — required field when status transitions to REJECTED';
