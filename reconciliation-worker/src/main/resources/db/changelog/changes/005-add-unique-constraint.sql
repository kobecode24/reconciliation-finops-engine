-- liquibase formatted sql

-- ═══════════════════════════════════════════════════════════════
--  005 — Performance Hardening: Composite UNIQUE Constraint
--  Defense-in-depth idempotency for Temporal retry safety.
--  Even if UUIDv5 generation has a bug, this prevents duplicate
--  business records at the database level.
-- ═══════════════════════════════════════════════════════════════

-- changeset finops-team:005-add-unique-constraint-tx-ref-source-batch
ALTER TABLE transactions
    ADD CONSTRAINT ux_tx_ref_source_batch
    UNIQUE (transaction_ref, source_type, batch_id);

COMMENT ON CONSTRAINT ux_tx_ref_source_batch ON transactions IS
    'Defense-in-depth: prevents duplicate business records during Temporal retry. '
    'Primary idempotency is via UUIDv5 deterministic PK + ON CONFLICT DO NOTHING. '
    'This constraint acts as a fallback if UUIDv5 generation is ever compromised.';

-- rollback ALTER TABLE transactions DROP CONSTRAINT IF EXISTS ux_tx_ref_source_batch;
