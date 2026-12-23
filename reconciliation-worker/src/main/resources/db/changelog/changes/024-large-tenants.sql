--liquibase formatted sql

--changeset finops:024-indexes
--comment: The old index did not begin with the tenant, so the start page of every tenant read the transactions of all of them
DROP INDEX IF EXISTS idx_transactions_match_status;
CREATE INDEX idx_tx_tenant_status ON transactions (tenant_id, match_status) WHERE system_to = '9999-12-31T23:59:59Z';
CREATE INDEX idx_tx_open ON transactions (batch_id) WHERE match_status = 'UNMATCHED' AND system_to = '9999-12-31T23:59:59Z';
CREATE INDEX idx_groups_page ON match_groups (run_id, id);

--changeset finops:024-run-totals splitStatements:false
--comment: Adding up the matches of a run took 9 seconds for a million of them. Now every change of a match adjusts the totals of its run
ALTER TABLE match_groups ADD COLUMN members INT NOT NULL DEFAULT 0;
UPDATE match_groups g SET members = c.members
FROM (SELECT group_id, count(*) AS members FROM match_group_members GROUP BY group_id) c WHERE c.group_id = g.id;

CREATE TABLE run_totals (
    run_id        UUID PRIMARY KEY REFERENCES reconciliation_runs (id) ON DELETE CASCADE,
    tenant_id     VARCHAR(100) NOT NULL,
    matched       BIGINT NOT NULL,   -- transactions
    discrepancies BIGINT NOT NULL,   -- groups
    pending       BIGINT NOT NULL    -- groups
);
ALTER TABLE run_totals ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON run_totals USING (tenant_id = current_setting('app.tenant', true))
    WITH CHECK (tenant_id = current_setting('app.tenant', true));
GRANT SELECT, INSERT, UPDATE ON run_totals TO finops_app;

-- What one group counts for
CREATE FUNCTION group_matched(status TEXT, discrepancy BOOLEAN, members INT) RETURNS INT LANGUAGE sql IMMUTABLE AS
    $$ SELECT CASE WHEN status IN ('CONFIRMED', 'UNMATCH_PROPOSED') AND NOT discrepancy THEN members ELSE 0 END $$;
CREATE FUNCTION group_discrepancy(status TEXT, discrepancy BOOLEAN) RETURNS INT LANGUAGE sql IMMUTABLE AS
    $$ SELECT CASE WHEN discrepancy AND status IN ('PROPOSED', 'CONFIRMED', 'UNMATCH_PROPOSED') THEN 1 ELSE 0 END $$;
CREATE FUNCTION group_pending(status TEXT) RETURNS INT LANGUAGE sql IMMUTABLE AS
    $$ SELECT CASE WHEN status IN ('PROPOSED', 'UNMATCH_PROPOSED') THEN 1 ELSE 0 END $$;

INSERT INTO run_totals (run_id, tenant_id, matched, discrepancies, pending)
SELECT run_id, tenant_id, sum(group_matched(status, discrepancy, members)), sum(group_discrepancy(status, discrepancy)),
       sum(group_pending(status))
FROM match_groups GROUP BY run_id, tenant_id;

CREATE FUNCTION add_to_run_totals() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO run_totals AS t (run_id, tenant_id, matched, discrepancies, pending)
    SELECT run_id, tenant_id, sum(group_matched(status, discrepancy, members)), sum(group_discrepancy(status, discrepancy)),
           sum(group_pending(status))
    FROM after GROUP BY run_id, tenant_id ORDER BY run_id
    ON CONFLICT (run_id) DO UPDATE SET matched = t.matched + EXCLUDED.matched,
        discrepancies = t.discrepancies + EXCLUDED.discrepancies, pending = t.pending + EXCLUDED.pending;
    IF TG_OP = 'UPDATE' THEN
        UPDATE run_totals t SET matched = t.matched - b.matched, discrepancies = t.discrepancies - b.discrepancies,
            pending = t.pending - b.pending
        FROM (SELECT run_id, sum(group_matched(status, discrepancy, members)) AS matched,
                     sum(group_discrepancy(status, discrepancy)) AS discrepancies, sum(group_pending(status)) AS pending
              FROM before GROUP BY run_id) b WHERE b.run_id = t.run_id;
    END IF;
    RETURN NULL;
END $$;

CREATE TRIGGER run_totals_insert AFTER INSERT ON match_groups REFERENCING NEW TABLE AS after
    FOR EACH STATEMENT EXECUTE FUNCTION add_to_run_totals();
CREATE TRIGGER run_totals_update AFTER UPDATE ON match_groups REFERENCING NEW TABLE AS after OLD TABLE AS before
    FOR EACH STATEMENT EXECUTE FUNCTION add_to_run_totals();

--changeset finops:024-run-files
--comment: Finding the files of a run through its transactions took 6 seconds for a million of them. Also, a file was no longer shown once its last open item had moved to the next run
CREATE TABLE run_files (
    run_id    UUID NOT NULL REFERENCES reconciliation_runs (id) ON DELETE CASCADE,
    batch_id  UUID NOT NULL REFERENCES reconciliation_batches (id),
    tenant_id VARCHAR(100) NOT NULL DEFAULT current_setting('app.tenant'),
    PRIMARY KEY (run_id, batch_id)
);
ALTER TABLE run_files ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON run_files USING (tenant_id = current_setting('app.tenant', true))
    WITH CHECK (tenant_id = current_setting('app.tenant', true));
GRANT SELECT, INSERT ON run_files TO finops_app;

INSERT INTO run_files (run_id, batch_id, tenant_id)
SELECT g.run_id, t.batch_id, t.tenant_id FROM match_groups g JOIN match_group_members m ON m.group_id = g.id
    JOIN transactions t ON t.row_id = m.transaction_id
UNION
SELECT k.run_id, t.batch_id, t.tenant_id FROM breaks k JOIN transactions t ON t.row_id = k.transaction_id;
