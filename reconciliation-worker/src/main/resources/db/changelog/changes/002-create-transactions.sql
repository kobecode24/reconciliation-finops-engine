-- liquibase formatted sql

-- ═══════════════════════════════════════════════════════════════
--  002 — Transactions
--  Individual financial records with DECIMAL(19,4) precision
--  JSONB raw_data with GIN index for flexible querying
-- ═══════════════════════════════════════════════════════════════

-- changeset finops-team:002-create-transactions
CREATE TABLE transactions (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    batch_id         UUID NOT NULL REFERENCES reconciliation_batches(id) ON DELETE CASCADE,
    source_type      VARCHAR(50)    NOT NULL,
    transaction_ref  VARCHAR(255)   NOT NULL,
    amount           DECIMAL(19,4)  NOT NULL,
    currency         VARCHAR(3)     NOT NULL DEFAULT 'USD',
    transaction_date DATE           NOT NULL,
    counterparty     VARCHAR(255),
    description      TEXT,
    match_status     VARCHAR(50)    NOT NULL DEFAULT 'UNMATCHED',
    matched_with_id  UUID,
    match_confidence DECIMAL(5,2),
    raw_data         JSONB,
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

COMMENT ON TABLE transactions IS 'Individual financial transaction records for reconciliation';
COMMENT ON COLUMN transactions.source_type IS 'INTERNAL (bank ledger) or EXTERNAL (counterparty statement)';
COMMENT ON COLUMN transactions.amount IS 'DECIMAL(19,4) — exact base-10 arithmetic, supports up to 999 trillion with 4dp for basis points';
COMMENT ON COLUMN transactions.match_status IS 'UNMATCHED → MATCHED → DISCREPANCY → MANUAL_REVIEW';
COMMENT ON COLUMN transactions.match_confidence IS 'Matching score 0.00–100.00 from the matching engine';
COMMENT ON COLUMN transactions.raw_data IS 'Original CSV/XLSX row data preserved as JSONB for auditability';

-- B-tree indexes for matching engine performance
CREATE INDEX idx_transactions_batch_id ON transactions(batch_id);
CREATE INDEX idx_transactions_ref ON transactions(transaction_ref);
CREATE INDEX idx_transactions_amount_date ON transactions(amount, transaction_date);
CREATE INDEX idx_transactions_match_status ON transactions(match_status);

-- GIN index on JSONB raw_data using jsonb_path_ops for containment queries (@>)
-- Enables fast search through original CSV/XLSX row data without sequential scans
CREATE INDEX idx_transactions_raw_data ON transactions USING GIN (raw_data jsonb_path_ops);

-- rollback DROP TABLE IF EXISTS transactions CASCADE;
