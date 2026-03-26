--liquibase formatted sql
--changeset finops:017-align-infinity-defaults

-- ═══════════════════════════════════════════════════════════════
--  Align PostgreSQL 'infinity' with Java Instant max sentinel
--
--  PROBLEM: Migration 014 used DEFAULT 'infinity' for system_to
--  and valid_to, but Hibernate maps java.time.Instant as a
--  concrete TIMESTAMPTZ. Instant.parse("9999-12-31T23:59:59Z")
--  is stored as '9999-12-31 23:59:59+00', NOT as 'infinity'.
--
--  This caused @SQLRestriction("system_to = 'infinity'") to
--  never match Hibernate-inserted rows, breaking bitemporal
--  version filtering entirely.
--
--  FIX: Convert all 'infinity' values to the sentinel timestamp
--  and change column defaults to match the Java entity.
-- ═══════════════════════════════════════════════════════════════

-- Step 1: Convert existing infinity values to the sentinel timestamp
UPDATE transactions
SET system_to = TIMESTAMP WITH TIME ZONE '9999-12-31T23:59:59Z'
WHERE system_to = 'infinity';

UPDATE transactions
SET valid_to = TIMESTAMP WITH TIME ZONE '9999-12-31T23:59:59Z'
WHERE valid_to = 'infinity';

-- Step 2: Change column defaults
ALTER TABLE transactions
ALTER COLUMN system_to SET DEFAULT TIMESTAMP WITH TIME ZONE '9999-12-31T23:59:59Z';

ALTER TABLE transactions
ALTER COLUMN valid_to SET DEFAULT TIMESTAMP WITH TIME ZONE '9999-12-31T23:59:59Z';

-- Step 3: Rebuild partial index with aligned sentinel value
DROP INDEX IF EXISTS idx_tx_current;
CREATE INDEX idx_tx_current
ON transactions (logical_transaction_id)
WHERE valid_to = TIMESTAMP WITH TIME ZONE '9999-12-31T23:59:59Z'
  AND system_to = TIMESTAMP WITH TIME ZONE '9999-12-31T23:59:59Z';

-- Step 4: Convert unique constraint to partial unique index
-- The bitemporal "close-and-insert" correction model creates a new row
-- with the SAME (transaction_ref, source_type, batch_id) as the closed
-- predecessor. A full unique constraint blocks this. Convert to a partial
-- unique index so uniqueness is only enforced among CURRENT versions.
ALTER TABLE transactions DROP CONSTRAINT IF EXISTS ux_tx_ref_source_batch;
CREATE UNIQUE INDEX ux_tx_ref_source_batch
ON transactions (transaction_ref, source_type, batch_id)
WHERE system_to = TIMESTAMP WITH TIME ZONE '9999-12-31T23:59:59Z';
