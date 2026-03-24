--liquibase formatted sql
--changeset finops:009-add-ai-columns

-- ═══════════════════════════════════════════════════════════════
--  AI Audit Columns — SOX 404 / COSO Compliance
--  Tracks AI reasoning, model version, and HITL approval chain.
-- ═══════════════════════════════════════════════════════════════

ALTER TABLE transactions ADD COLUMN ai_reasoning TEXT;
ALTER TABLE transactions ADD COLUMN ai_model VARCHAR(100);
ALTER TABLE transactions ADD COLUMN approved_at TIMESTAMP;
ALTER TABLE transactions ADD COLUMN approved_by VARCHAR(100);

-- Partial index for HITL review queue: "show me all AI_SUGGESTED transactions awaiting approval"
-- Covers only AI_SUGGESTED rows — near-zero storage overhead on non-AI workloads.
CREATE INDEX idx_transactions_ai_review
    ON transactions (match_status) WHERE match_status = 'AI_SUGGESTED';

COMMENT ON COLUMN transactions.ai_reasoning IS 'AI chain-of-thought for SOX 404 audit trail';
COMMENT ON COLUMN transactions.ai_model IS 'Exact model+quantization version for ITGC tracking (e.g. qwen3:4b-q4_K_M-2507)';
COMMENT ON COLUMN transactions.approved_at IS 'HITL approval timestamp (NULL = pending review)';
COMMENT ON COLUMN transactions.approved_by IS 'SSO User ID of the approving analyst';
