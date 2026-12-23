--liquibase formatted sql

-- ═══════════════════════════════════════════════════════════════
--  Reconciliation across files
--
--    account ── batch (one uploaded statement, bank or ERP side)
--       └────── run ── match group ── members
--                └──── break (one open item, one reason)
--
--  Data from before belongs to the tenant ${legacyTenant}. Every old batch held both sides, so it
--  becomes a run of its own.
-- ═══════════════════════════════════════════════════════════════

--changeset finops:019-role splitStatements:false
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'finops_app') THEN
        CREATE ROLE finops_app NOLOGIN;
    END IF;
END
$$;

--changeset finops:019-accounts
CREATE TABLE accounts (
    id          UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id   VARCHAR(63)  NOT NULL DEFAULT current_setting('app.tenant', true) CHECK (tenant_id <> ''),
    name        VARCHAR(100) NOT NULL,
    number      VARCHAR(50),
    currency    VARCHAR(3)   NOT NULL,
    created_by  VARCHAR(255) NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, name)
);

--changeset finops:019-users
CREATE TABLE users (
    tenant_id  VARCHAR(63)  NOT NULL DEFAULT current_setting('app.tenant', true) CHECK (tenant_id <> ''),
    id         VARCHAR(255) NOT NULL,
    name       VARCHAR(255) NOT NULL,
    email      VARCHAR(255),
    seen_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, id)
);
COMMENT ON TABLE users IS 'Names for the user ids stored everywhere else. Filled from the tokens; Keycloak stays the source';

--changeset finops:019-batches
ALTER TABLE reconciliation_batches
    ADD COLUMN tenant_id       VARCHAR(63),
    ADD COLUMN account_id      UUID REFERENCES accounts (id),
    ADD COLUMN side            VARCHAR(4) CHECK (side IN ('BANK', 'ERP')),
    ADD COLUMN opening_balance NUMERIC(19, 4),
    ADD COLUMN closing_balance NUMERIC(19, 4),
    ADD COLUMN sha256          CHAR(64),
    ADD COLUMN auto_reconcile  BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN synthetic       BOOLEAN NOT NULL DEFAULT false;
UPDATE reconciliation_batches SET tenant_id = '${legacyTenant}';
ALTER TABLE reconciliation_batches
    ALTER COLUMN tenant_id SET NOT NULL,
    ALTER COLUMN tenant_id SET DEFAULT current_setting('app.tenant', true),
    ADD CHECK (tenant_id <> ''),
    ADD CHECK ((account_id IS NULL) = (side IS NULL));
CREATE INDEX idx_batches_tenant ON reconciliation_batches (tenant_id, created_at DESC);
-- The same file twice would double every transaction of the account
CREATE UNIQUE INDEX ux_batches_file ON reconciliation_batches (tenant_id, account_id, side, sha256)
    WHERE status = 'IMPORTED' AND account_id IS NOT NULL;

--changeset finops:019-rule-versions
CREATE TABLE rule_versions (
    tenant_id   VARCHAR(63)  NOT NULL DEFAULT current_setting('app.tenant', true) CHECK (tenant_id <> ''),
    version     INT          NOT NULL,
    rules       JSONB        NOT NULL,
    comment     VARCHAR(500) NOT NULL,
    created_by  VARCHAR(255) NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, version)
);
COMMENT ON TABLE rule_versions IS 'Append-only; the highest version is in use. Without any, the defaults in RuleSet apply (version 0)';
DROP TABLE reconciliation_rules;

--changeset finops:019-runs
CREATE TABLE reconciliation_runs (
    id            UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id     VARCHAR(63)  NOT NULL DEFAULT current_setting('app.tenant', true) CHECK (tenant_id <> ''),
    name          VARCHAR(200) NOT NULL,
    account_id    UUID         REFERENCES accounts (id),
    batch_id      UUID         REFERENCES reconciliation_batches (id),
    period_from   DATE,
    period_to     DATE,
    rule_version  INT          NOT NULL,
    rules         JSONB        NOT NULL,
    status        VARCHAR(20)  NOT NULL,
    error_message TEXT,
    created_by    VARCHAR(255) NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    completed_at  TIMESTAMPTZ,
    signed_off_by VARCHAR(255),
    signed_off_at TIMESTAMPTZ,
    sign_off_note TEXT,
    report_key    VARCHAR(500),
    report_sha256 CHAR(64),
    CHECK ((account_id IS NULL) <> (batch_id IS NULL))
);
COMMENT ON COLUMN reconciliation_runs.batch_id IS 'Set for a single file that holds both sides, instead of an account';
COMMENT ON COLUMN reconciliation_runs.rules IS 'Copy of the rules, so that the run can be repeated';
CREATE INDEX idx_runs_tenant ON reconciliation_runs (tenant_id, created_at DESC);
-- Two runs that match the same open items at the same time would get in each other's way
CREATE UNIQUE INDEX ux_runs_matching ON reconciliation_runs (account_id) WHERE status = 'MATCHING';

--changeset finops:019-match-groups
DROP TABLE match_group_members;
DROP TABLE match_groups;
CREATE TABLE match_groups (
    id            UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id     VARCHAR(63)   NOT NULL DEFAULT current_setting('app.tenant', true) CHECK (tenant_id <> ''),
    run_id        UUID          NOT NULL REFERENCES reconciliation_runs (id),
    rule          VARCHAR(20)   NOT NULL,
    status        VARCHAR(20)   NOT NULL,
    residual      NUMERIC(19,4) NOT NULL,
    currency      VARCHAR(3)    NOT NULL,
    discrepancy   BOOLEAN       NOT NULL DEFAULT false,
    confidence    INT           NOT NULL CHECK (confidence BETWEEN 0 AND 100),
    reason        TEXT,
    model         VARCHAR(100),
    proposed_by   VARCHAR(255),
    decided_by    VARCHAR(255),
    decided_at    TIMESTAMPTZ,
    decision_note TEXT,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version       INT           NOT NULL DEFAULT 0
);
COMMENT ON COLUMN match_groups.proposed_by IS 'The person who proposed the match, or to take it apart. NULL: rules or model';
CREATE INDEX idx_groups_run ON match_groups (run_id, status);
CREATE INDEX idx_groups_pending ON match_groups (tenant_id, created_at) WHERE status IN ('PROPOSED', 'UNMATCH_PROPOSED');

CREATE TABLE match_group_members (
    group_id       UUID        NOT NULL REFERENCES match_groups (id),
    transaction_id UUID        NOT NULL,
    tenant_id      VARCHAR(63) NOT NULL DEFAULT current_setting('app.tenant', true) CHECK (tenant_id <> ''),
    PRIMARY KEY (group_id, transaction_id)
);
CREATE INDEX idx_members_transaction ON match_group_members (transaction_id);

--changeset finops:019-transactions
ALTER TABLE transactions
    ADD COLUMN tenant_id         VARCHAR(63),
    ADD COLUMN side              VARCHAR(4) CHECK (side IN ('BANK', 'ERP')),
    ADD COLUMN row_number        INT,
    ADD COLUMN match_group_id    UUID REFERENCES match_groups (id),
    ADD COLUMN corrected_by      VARCHAR(255),
    ADD COLUMN correction_reason TEXT,
    ALTER COLUMN transaction_ref DROP NOT NULL,
    ALTER COLUMN source_type     DROP NOT NULL;
UPDATE transactions t SET
    tenant_id  = '${legacyTenant}',
    side       = CASE WHEN upper(source_type) LIKE 'BANK%' THEN 'BANK' ELSE 'ERP' END,
    row_number = n.number
FROM (SELECT logical_transaction_id AS id,
             row_number() OVER (PARTITION BY batch_id ORDER BY min(created_at), logical_transaction_id) AS number
      FROM transactions GROUP BY batch_id, logical_transaction_id) n
WHERE n.id = t.logical_transaction_id;
ALTER TABLE transactions
    ALTER COLUMN tenant_id SET NOT NULL,
    ALTER COLUMN tenant_id SET DEFAULT current_setting('app.tenant', true),
    ADD CHECK (tenant_id <> ''),
    ALTER COLUMN side SET NOT NULL,
    ALTER COLUMN row_number SET NOT NULL;

-- Two equal rows in one file are two transactions, so the position identifies them
DROP INDEX ux_tx_ref_source_batch;
CREATE UNIQUE INDEX ux_tx_batch_row ON transactions (batch_id, row_number)
    WHERE system_to = TIMESTAMP WITH TIME ZONE '9999-12-31T23:59:59Z';
CREATE INDEX idx_tx_group ON transactions (match_group_id) WHERE match_group_id IS NOT NULL;

--changeset finops:019-breaks
CREATE TABLE breaks (
    id             UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id      VARCHAR(63) NOT NULL DEFAULT current_setting('app.tenant', true) CHECK (tenant_id <> ''),
    transaction_id UUID        NOT NULL,
    run_id         UUID        NOT NULL REFERENCES reconciliation_runs (id),
    reason         VARCHAR(30) NOT NULL,
    status         VARCHAR(10) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'MATCHED', 'CLOSED')),
    assignee       VARCHAR(255),
    due_date       DATE        NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    closed_by      VARCHAR(255),
    closed_at      TIMESTAMPTZ,
    close_note     TEXT,
    version        INT         NOT NULL DEFAULT 0
);
COMMENT ON COLUMN breaks.run_id IS 'The last run that tried to match the item';
COMMENT ON COLUMN breaks.status IS 'MATCHED: found its match later. CLOSED: settled by a person without a match';
CREATE UNIQUE INDEX ux_breaks_open ON breaks (transaction_id) WHERE status = 'OPEN';
CREATE INDEX idx_breaks_queue ON breaks (tenant_id, status, due_date);
CREATE INDEX idx_breaks_run ON breaks (run_id);

CREATE TABLE break_comments (
    id         UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id  VARCHAR(63) NOT NULL DEFAULT current_setting('app.tenant', true) CHECK (tenant_id <> ''),
    break_id   UUID        NOT NULL REFERENCES breaks (id),
    author     VARCHAR(255) NOT NULL,
    text       TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_break_comments ON break_comments (break_id, created_at);

--changeset finops:019-old-data
INSERT INTO reconciliation_runs (tenant_id, name, batch_id, rule_version, rules, status, created_by, created_at, completed_at)
SELECT tenant_id, left(file_name, 200), id, 0, '{"amountTolerancePercent": 0.5, "amountToleranceAbsolute": 5, "dateWindowDays": 3, "referenceWindowDays": 90, "nameSimilarity": 0.88, "maxGroupSize": 5, "groupWindowDays": 45, "fxTolerancePercent": 1}', 'COMPLETED', uploaded_by, created_at, coalesce(completed_at, updated_at)
FROM reconciliation_batches WHERE status IN ('MATCHED', 'AWAITING_REVIEW', 'COMPLETED');

-- Pairs that point at each other. The group gets the id of the bank row.
INSERT INTO match_groups (id, tenant_id, run_id, rule, status, residual, currency, discrepancy, confidence, reason, model, decided_by, decided_at, decision_note, created_at)
SELECT b.row_id, b.tenant_id, r.id,
       CASE WHEN b.ai_model IS NOT NULL OR e.ai_model IS NOT NULL THEN 'AI'
            WHEN b.amount = e.amount THEN 'EXACT' ELSE 'TOLERANCE' END,
       'CONFIRMED', b.amount - e.amount, b.currency, b.match_status = 'DISCREPANCY',
       least(100, greatest(0, coalesce(b.match_confidence, e.match_confidence, 0)))::int,
       coalesce(b.ai_reasoning, e.ai_reasoning), coalesce(b.ai_model, e.ai_model),
       coalesce(b.approved_by, e.approved_by), coalesce(b.approved_at, e.approved_at),
       coalesce(b.review_rationale, e.review_rationale), b.created_at
FROM transactions b
JOIN transactions e ON e.row_id = b.matched_with_id AND e.matched_with_id = b.row_id
JOIN reconciliation_runs r ON r.batch_id = b.batch_id
WHERE b.side = 'BANK' AND e.side = 'ERP'
  AND b.system_to = TIMESTAMP WITH TIME ZONE '9999-12-31T23:59:59Z'
  AND e.system_to = TIMESTAMP WITH TIME ZONE '9999-12-31T23:59:59Z';
INSERT INTO match_group_members (group_id, transaction_id, tenant_id)
SELECT g.id, t.row_id, g.tenant_id FROM match_groups g JOIN transactions t ON g.id IN (t.row_id, t.matched_with_id);
UPDATE transactions t SET match_group_id = m.group_id FROM match_group_members m WHERE m.transaction_id = t.row_id;

-- Everything else is open, also single rows that were approved without a partner
UPDATE transactions SET match_status = CASE
    WHEN match_group_id IS NULL THEN 'UNMATCHED'
    WHEN match_status = 'DISCREPANCY' THEN 'DISCREPANCY'
    ELSE 'MATCHED' END;
INSERT INTO breaks (tenant_id, transaction_id, run_id, reason, due_date, created_at)
SELECT t.tenant_id, t.row_id, r.id, 'NO_CANDIDATE', current_date + 7, t.created_at
FROM transactions t JOIN reconciliation_runs r ON r.batch_id = t.batch_id
WHERE t.match_group_id IS NULL AND t.system_to = TIMESTAMP WITH TIME ZONE '9999-12-31T23:59:59Z';

UPDATE reconciliation_batches SET status = 'IMPORTED' WHERE status IN ('MATCHED', 'AWAITING_REVIEW', 'COMPLETED');

DROP INDEX idx_transactions_ai_review;
DROP INDEX idx_transactions_approved;
DROP INDEX idx_transactions_rejected;
ALTER TABLE transactions
    DROP COLUMN matched_with_id, DROP COLUMN match_confidence, DROP COLUMN ai_reasoning, DROP COLUMN ai_model,
    DROP COLUMN approved_at, DROP COLUMN approved_by, DROP COLUMN review_rationale, DROP COLUMN rejection_reason;
ALTER TABLE reconciliation_batches
    DROP COLUMN matched_records, DROP COLUMN unmatched_records, DROP COLUMN discrepancies;

--changeset finops:019-processed-files
--comment: Was only written by a stub; the hash is now part of the batch
DROP TABLE processed_files;

--changeset finops:019-outbox
--comment: The relay publishes inside the transaction that locks the rows, so a crash can no longer leave an event half sent. Sent events are deleted; the audit log keeps the history
ALTER TABLE outbox_events
    ADD COLUMN topic           VARCHAR(100),
    ADD COLUMN next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now();
UPDATE outbox_events SET topic = 'finops.audit.events',
    payload = payload || jsonb_build_object('eventId', id, 'tenantId', '${legacyTenant}', 'eventType', event_type,
        'entityType', aggregate_type, 'entityId', aggregate_id, 'occurredAt', created_at,
        'actor', coalesce(payload ->> 'actor', 'system'), 'action', coalesce(payload ->> 'action', 'STATUS_CHANGE'));
DELETE FROM outbox_events WHERE status = 'SENT';
DROP INDEX idx_outbox_pending;
DROP INDEX idx_outbox_failed;
DROP INDEX idx_outbox_in_progress;
DROP INDEX idx_outbox_aggregate;
ALTER TABLE outbox_events
    ALTER COLUMN topic SET NOT NULL,
    ALTER COLUMN retry_count SET NOT NULL,
    DROP COLUMN status, DROP COLUMN sent_at, DROP COLUMN aggregate_type, DROP COLUMN event_type;
ALTER TABLE outbox_events RENAME COLUMN aggregate_id TO message_key;
CREATE INDEX idx_outbox_due ON outbox_events (next_attempt_at, created_at);

--changeset finops:019-row-level-security splitStatements:false
--comment: The services connect as finops_app, which owns no table and therefore cannot bypass the policies
DO $$
DECLARE
    name TEXT;
BEGIN
    FOREACH name IN ARRAY ARRAY['users', 'accounts', 'reconciliation_batches', 'rule_versions', 'reconciliation_runs',
        'match_groups', 'match_group_members', 'transactions', 'breaks', 'break_comments'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', name);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_setting(''app.tenant'', true)) '
            || 'WITH CHECK (tenant_id = current_setting(''app.tenant'', true))', name);
        EXECUTE format('GRANT SELECT, INSERT, UPDATE ON %I TO finops_app', name);
    END LOOP;
END
$$;

--changeset finops:019-grants-model splitStatements:false
--comment: The user of the model's tools exists only where the model is used
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'finops_ai_agent') THEN
        GRANT SELECT ON transactions TO finops_ai_agent;
    END IF;
END
$$;

--changeset finops:019-grants
GRANT USAGE ON SCHEMA public TO finops_app;
-- History that must not be changed later
REVOKE UPDATE ON rule_versions, break_comments, match_group_members, accounts FROM finops_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON outbox_events, semantic_cache TO finops_app;
GRANT SELECT, INSERT, UPDATE ON fx_rates TO finops_app;
