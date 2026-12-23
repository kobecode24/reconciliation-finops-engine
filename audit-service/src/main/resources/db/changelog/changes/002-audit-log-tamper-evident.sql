--liquibase formatted sql

-- ═══════════════════════════════════════════════════════════════
--  Audit log, second version:
--    • tenant_id with row-level security
--    • hash chain per tenant: every row contains the hash of the one before it
--    • monthly partitions, so that old months can be archived and dropped
--    • UPDATE, DELETE and TRUNCATE are refused by the database, not only by the application
--
--  The service connects as finops_app, which owns nothing. What it must do beyond INSERT and
--  SELECT goes through the SECURITY DEFINER functions below.
-- ═══════════════════════════════════════════════════════════════

--changeset finops:audit-002-role splitStatements:false
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'finops_app') THEN
        CREATE ROLE finops_app NOLOGIN;
    END IF;
END
$$;

--changeset finops:audit-002-tables
ALTER TABLE audit_log RENAME TO audit_log_v1;

CREATE TABLE audit_log (
    id              UUID          NOT NULL,
    tenant_id       VARCHAR(63)   NOT NULL,
    event_id        UUID          NOT NULL,
    event_type      VARCHAR(100)  NOT NULL,
    entity_type     VARCHAR(100)  NOT NULL,
    entity_id       UUID          NOT NULL,
    action          VARCHAR(50)   NOT NULL,
    actor           VARCHAR(255)  NOT NULL,
    previous_state  JSONB,
    new_state       JSONB,
    metadata        JSONB,
    ip_address      VARCHAR(45),
    trace_id        VARCHAR(64),
    created_at      TIMESTAMPTZ   NOT NULL,
    chain_seq       BIGINT        NOT NULL,
    prev_hash       CHAR(64)      NOT NULL,
    row_hash        CHAR(64)      NOT NULL,
    PRIMARY KEY (id, created_at)
) PARTITION BY RANGE (created_at);

CREATE INDEX idx_audit_chain    ON audit_log (tenant_id, chain_seq);
CREATE INDEX idx_audit_created  ON audit_log (tenant_id, created_at DESC);
CREATE INDEX idx_audit_entity   ON audit_log (tenant_id, entity_type, entity_id);
CREATE INDEX idx_audit_actor    ON audit_log (tenant_id, actor);

COMMENT ON TABLE audit_log IS 'Append-only. chain_seq, prev_hash and row_hash are set by a trigger';

-- Newest hash per tenant
CREATE TABLE audit_chain_head (
    tenant_id  VARCHAR(63) PRIMARY KEY,
    chain_seq  BIGINT      NOT NULL,
    row_hash   CHAR(64)    NOT NULL
);

-- Events already stored: Kafka can deliver one twice. A partitioned table cannot have a unique
-- key without the partition column, hence a table of its own.
CREATE TABLE audit_event_ids (
    event_id   UUID        PRIMARY KEY,
    stored_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Months that were moved to object storage. The chain of the rows still here continues from
-- last_seq/last_hash.
CREATE TABLE audit_archives (
    month       DATE         NOT NULL,
    tenant_id   VARCHAR(63)  NOT NULL,
    last_seq    BIGINT       NOT NULL,
    last_hash   CHAR(64)     NOT NULL,
    object_key  VARCHAR(500) NOT NULL,
    sha256      CHAR(64)     NOT NULL,
    archived_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (month, tenant_id)
);

--changeset finops:audit-002-functions splitStatements:false
CREATE FUNCTION audit_row_hash(
    prev_hash TEXT, chain_seq BIGINT, tenant_id TEXT, id UUID, event_id UUID, event_type TEXT,
    entity_type TEXT, entity_id UUID, action TEXT, actor TEXT, previous_state JSONB, new_state JSONB,
    metadata JSONB, ip_address TEXT, trace_id TEXT, created_at TIMESTAMPTZ) RETURNS CHAR(64)
LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$
    -- A JSON array keeps the fields apart and NULL different from ''. The time is written as a
    -- number because its text form depends on the session's time zone.
    SELECT encode(sha256(convert_to(jsonb_build_array(
        prev_hash, chain_seq, tenant_id, id, event_id, event_type, entity_type, entity_id, action, actor,
        previous_state, new_state, metadata, ip_address, trace_id, extract(epoch FROM created_at))::text, 'UTF8')), 'hex')
$$;

CREATE FUNCTION audit_log_append() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
    head audit_chain_head%ROWTYPE;
BEGIN
    INSERT INTO audit_chain_head VALUES (NEW.tenant_id, 0, repeat('0', 64)) ON CONFLICT DO NOTHING;
    -- The row lock makes concurrent inserts of one tenant wait for each other
    SELECT * INTO head FROM audit_chain_head h WHERE h.tenant_id = NEW.tenant_id FOR UPDATE;

    NEW.chain_seq := head.chain_seq + 1;
    NEW.prev_hash := head.row_hash;
    NEW.row_hash  := audit_row_hash(NEW.prev_hash, NEW.chain_seq, NEW.tenant_id, NEW.id, NEW.event_id,
        NEW.event_type, NEW.entity_type, NEW.entity_id, NEW.action, NEW.actor, NEW.previous_state,
        NEW.new_state, NEW.metadata, NEW.ip_address, NEW.trace_id, NEW.created_at);

    UPDATE audit_chain_head h SET chain_seq = NEW.chain_seq, row_hash = NEW.row_hash
    WHERE h.tenant_id = NEW.tenant_id;
    RETURN NEW;
END
$$;

CREATE TRIGGER audit_log_append BEFORE INSERT ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_append();

CREATE FUNCTION audit_log_refuse_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only: % is not allowed', TG_OP;
END
$$;

CREATE TRIGGER audit_log_no_change BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_refuse_change();
CREATE TRIGGER audit_log_no_truncate BEFORE TRUNCATE ON audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION audit_log_refuse_change();

-- Creates the partitions from the given month until months_ahead months after today
CREATE FUNCTION audit_create_partitions(first_month DATE, months_ahead INT) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
    month DATE := date_trunc('month', first_month);
BEGIN
    WHILE month <= date_trunc('month', now() AT TIME ZONE 'UTC') + make_interval(months => months_ahead) LOOP
        EXECUTE format('CREATE TABLE IF NOT EXISTS %I PARTITION OF audit_log FOR VALUES FROM (%L) TO (%L)',
            'audit_log_' || to_char(month, 'YYYY_MM'),
            month::timestamp AT TIME ZONE 'UTC', (month + interval '1 month')::timestamp AT TIME ZONE 'UTC');
        month := month + interval '1 month';
    END LOOP;
END
$$;

-- Checks every stored row of a tenant. broken_at is the first position that does not fit
CREATE FUNCTION audit_verify_chain(tenant TEXT) RETURNS TABLE (row_count BIGINT, broken_at BIGINT)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
    WITH start AS (
        SELECT coalesce(max(last_seq), 0) AS seq,
               coalesce((array_agg(last_hash ORDER BY last_seq DESC))[1], repeat('0', 64)) AS hash
        FROM audit_archives WHERE tenant_id = tenant
    ), checked AS (
        SELECT a.chain_seq,
               a.chain_seq = coalesce(lag(a.chain_seq) OVER w, s.seq) + 1
               AND a.prev_hash = coalesce(lag(a.row_hash) OVER w, s.hash)
               AND a.row_hash = audit_row_hash(a.prev_hash, a.chain_seq, a.tenant_id, a.id, a.event_id,
                    a.event_type, a.entity_type, a.entity_id, a.action, a.actor, a.previous_state,
                    a.new_state, a.metadata, a.ip_address, a.trace_id, a.created_at) AS ok
        FROM audit_log a CROSS JOIN start s
        WHERE a.tenant_id = tenant
        WINDOW w AS (ORDER BY a.chain_seq)
    ), totals AS (
        SELECT count(*) AS n, min(c.chain_seq) FILTER (WHERE NOT c.ok) AS broken, max(c.chain_seq) AS last
        FROM checked c
    )
    -- Rows missing at the end show as a difference to the chain head
    SELECT t.n, coalesce(t.broken, CASE
        WHEN h.chain_seq <> coalesce(t.last, s.seq) THEN coalesce(t.last, s.seq) + 1 END)
    FROM totals t CROSS JOIN start s
    LEFT JOIN audit_chain_head h ON h.tenant_id = tenant
$$;

CREATE FUNCTION audit_chain_heads() RETURNS TABLE (tenant_id VARCHAR, chain_seq BIGINT, row_hash CHAR(64))
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
    SELECT * FROM audit_chain_head ORDER BY tenant_id
$$;

-- Complete months older than keep_months, oldest first
CREATE FUNCTION audit_months_to_archive(keep_months INT) RETURNS SETOF DATE
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
    SELECT m FROM (
        SELECT to_date(substring(c.relname FROM 'audit_log_(\d{4}_\d{2})$'), 'YYYY_MM') AS m
        FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid
        WHERE i.inhparent = 'audit_log'::regclass) p
    WHERE m < date_trunc('month', now() AT TIME ZONE 'UTC') - make_interval(months => greatest(keep_months, 12))
    ORDER BY m
$$;

CREATE FUNCTION audit_export_month(month DATE) RETURNS TABLE (tenant_id VARCHAR, line TEXT)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
    SELECT a.tenant_id, to_jsonb(a)::text FROM audit_log a
    WHERE a.created_at >= month::timestamp AT TIME ZONE 'UTC'
      AND a.created_at < (month + interval '1 month')::timestamp AT TIME ZONE 'UTC'
    ORDER BY a.tenant_id, a.chain_seq
$$;

-- Drops a month after its archive was stored. Refuses months younger than a year and months that
-- are not the oldest one: a gap in the middle of the chain could not be verified any more.
CREATE FUNCTION audit_drop_month(month DATE, object_key TEXT, sha256 TEXT) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
    IF month IS DISTINCT FROM (SELECT m FROM audit_months_to_archive(12) m LIMIT 1) THEN
        RAISE EXCEPTION 'Month % may not be dropped', month;
    END IF;
    INSERT INTO audit_archives (month, tenant_id, last_seq, last_hash, object_key, sha256)
    SELECT DISTINCT ON (a.tenant_id) audit_drop_month.month, a.tenant_id, a.chain_seq, a.row_hash,
           audit_drop_month.object_key, audit_drop_month.sha256
    FROM audit_log a
    WHERE a.created_at >= audit_drop_month.month::timestamp AT TIME ZONE 'UTC'
      AND a.created_at < (audit_drop_month.month + interval '1 month')::timestamp AT TIME ZONE 'UTC'
    ORDER BY a.tenant_id, a.chain_seq DESC;
    EXECUTE format('DROP TABLE %I', 'audit_log_' || to_char(audit_drop_month.month, 'YYYY_MM'));
END
$$;

--changeset finops:audit-002-data
SELECT audit_create_partitions(
    coalesce((SELECT min(created_at)::date FROM audit_log_v1), current_date), 3);

INSERT INTO audit_log (id, tenant_id, event_id, event_type, entity_type, entity_id, action, actor,
                       previous_state, new_state, metadata, ip_address, trace_id, created_at,
                       chain_seq, prev_hash, row_hash)
SELECT id, '${legacyTenant}', id, event_type, entity_type, entity_id, action, actor,
       previous_state, new_state, metadata, ip_address, trace_id, created_at, 0, '', ''
FROM audit_log_v1 ORDER BY created_at, id;

DROP TABLE audit_log_v1;

--changeset finops:audit-002-access
ALTER TABLE audit_log ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON audit_log
    USING (tenant_id = current_setting('app.tenant', true))
    WITH CHECK (tenant_id = current_setting('app.tenant', true));

GRANT USAGE ON SCHEMA public TO finops_app;
GRANT SELECT, INSERT ON audit_log TO finops_app;
GRANT INSERT ON audit_event_ids TO finops_app;

-- Functions are callable by everyone unless this is taken away
REVOKE EXECUTE ON FUNCTION audit_create_partitions(DATE, INT), audit_verify_chain(TEXT), audit_chain_heads(),
    audit_months_to_archive(INT), audit_export_month(DATE), audit_drop_month(DATE, TEXT, TEXT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION audit_create_partitions(DATE, INT), audit_verify_chain(TEXT), audit_chain_heads(),
    audit_months_to_archive(INT), audit_export_month(DATE), audit_drop_month(DATE, TEXT, TEXT) TO finops_app;
