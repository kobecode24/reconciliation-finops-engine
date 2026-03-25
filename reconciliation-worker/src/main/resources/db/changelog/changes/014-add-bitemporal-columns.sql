--liquibase formatted sql
--changeset finops:014-add-bitemporal-columns

-- ═══════════════════════════════════════════════════════════════
--  Phase 2: Bitemporality (SQL:2011 Standard)
--  Adds bitemporal time dimensions + surrogate row_id PK.
--
--  EXECUTION TRAP #1 (Fact-Checked — Vlad Mihalcea):
--  Hibernate L1 cache is Map<@Id, Entity>. In a bitemporal table,
--  correcting a transaction creates multiple rows with the SAME id.
--  The L1 cache silently overwrites historical versions.
--
--  FIX: row_id is the TRUE PK. id becomes logical_transaction_id
--  (non-unique, indexed for grouping versions).
-- ═══════════════════════════════════════════════════════════════

-- Step 1: Add surrogate row_id PK
ALTER TABLE transactions ADD COLUMN IF NOT EXISTS row_id UUID DEFAULT gen_random_uuid();
UPDATE transactions SET row_id = gen_random_uuid() WHERE row_id IS NULL;
ALTER TABLE transactions ALTER COLUMN row_id SET NOT NULL;

-- Step 2: Drop old PK and rename id -> logical_transaction_id
ALTER TABLE transactions DROP CONSTRAINT IF EXISTS transactions_pkey;
ALTER TABLE transactions RENAME COLUMN id TO logical_transaction_id;
ALTER TABLE transactions ADD PRIMARY KEY (row_id);

-- Step 3: Index for grouping versions of the same logical entity
CREATE INDEX IF NOT EXISTS idx_tx_logical_id ON transactions (logical_transaction_id);

-- Step 4: Bitemporal columns (SQL:2011 standard)
ALTER TABLE transactions
ADD COLUMN IF NOT EXISTS valid_from TIMESTAMPTZ,
ADD COLUMN IF NOT EXISTS valid_to TIMESTAMPTZ DEFAULT 'infinity',
ADD COLUMN IF NOT EXISTS system_from TIMESTAMPTZ DEFAULT NOW(),
ADD COLUMN IF NOT EXISTS system_to TIMESTAMPTZ DEFAULT 'infinity';

-- Step 5: Backfill existing rows
UPDATE transactions
SET valid_from = (transaction_date::date)::timestamptz AT TIME ZONE 'UTC',
    system_from = created_at
WHERE valid_from IS NULL;

-- Step 6: NOT NULL after backfill
ALTER TABLE transactions ALTER COLUMN valid_from SET NOT NULL;
ALTER TABLE transactions ALTER COLUMN system_from SET NOT NULL;

-- Step 7: Fillfactor 80% — reserves 20% free space for HOT updates (Report 2)
ALTER TABLE transactions SET (fillfactor = 80);

-- Step 8: Partial index for "current" rows (active in both dimensions)
CREATE INDEX IF NOT EXISTS idx_tx_current
ON transactions (logical_transaction_id)
WHERE valid_to = 'infinity' AND system_to = 'infinity';

-- Step 9: GiST indexes for temporal range queries
CREATE INDEX IF NOT EXISTS idx_tx_valid_range
ON transactions USING GIST (tstzrange(valid_from, valid_to));

CREATE INDEX IF NOT EXISTS idx_tx_system_range
ON transactions USING GIST (tstzrange(system_from, system_to));
