--liquibase formatted sql
--changeset finops:015-create-match-groups

-- ═══════════════════════════════════════════════════════════════
--  Phase 3: Many-to-Many Match Groups
--  Supports N:M transaction matching (e.g., 3 invoices → 1 payment)
--  via a junction table linking transactions to match groups.
-- ═══════════════════════════════════════════════════════════════

-- Match group: represents a set of transactions that net to zero
CREATE TABLE IF NOT EXISTS match_groups (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    group_ref     VARCHAR(100) NOT NULL,         -- human-readable group reference
    match_type    VARCHAR(50)  NOT NULL,          -- EXACT, SUBSET_SUM, AI_SUGGESTED
    net_difference DECIMAL(19,4) DEFAULT 0,      -- residual after matching
    confidence    DECIMAL(5,2),                   -- 0-100 match confidence
    status        VARCHAR(50)  NOT NULL DEFAULT 'PENDING',  -- PENDING, CONFIRMED, REJECTED
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    confirmed_by  VARCHAR(100),                   -- Keycloak subject ID
    confirmed_at  TIMESTAMPTZ
);

-- Junction table: M:N between transactions and match groups
CREATE TABLE IF NOT EXISTS match_group_members (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    match_group_id  UUID NOT NULL REFERENCES match_groups(id) ON DELETE CASCADE,
    transaction_id  UUID NOT NULL,  -- references transactions.row_id
    side            VARCHAR(10) NOT NULL CHECK (side IN ('DEBIT', 'CREDIT')),
    amount          DECIMAL(19,4) NOT NULL,
    UNIQUE (match_group_id, transaction_id)
);

-- Performance indexes
CREATE INDEX IF NOT EXISTS idx_mg_status ON match_groups (status);
CREATE INDEX IF NOT EXISTS idx_mgm_group ON match_group_members (match_group_id);
CREATE INDEX IF NOT EXISTS idx_mgm_tx ON match_group_members (transaction_id);

COMMENT ON TABLE match_groups IS 'N:M match groups — Phase 3 many-to-many matching';
COMMENT ON TABLE match_group_members IS 'Junction table linking transactions to match groups';
