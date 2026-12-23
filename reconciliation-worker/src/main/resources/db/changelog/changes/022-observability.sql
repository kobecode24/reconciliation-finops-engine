--liquibase formatted sql

--changeset finops:022-outbox-trace
ALTER TABLE outbox_events ADD COLUMN trace_parent VARCHAR(55);
COMMENT ON COLUMN outbox_events.trace_parent IS 'W3C trace context of the change, so that the trace goes on when the event is sent';

--changeset finops:022-business-stats splitStatements:false
--comment: Row-level security hides the tables from everything that has no tenant. The metrics need sums over all of them, and nothing else
CREATE FUNCTION business_stats(OUT open_items BIGINT, OUT overdue_items BIGINT, OUT pending_proposals BIGINT,
                               OUT unfinished_batches BIGINT)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
    SELECT (SELECT count(*) FROM breaks WHERE status = 'OPEN'),
           (SELECT count(*) FROM breaks WHERE status = 'OPEN' AND due_date < current_date),
           (SELECT count(*) FROM match_groups WHERE status IN ('PROPOSED', 'UNMATCH_PROPOSED')),
           (SELECT count(*) FROM reconciliation_batches WHERE status IN ('PENDING', 'PROCESSING')
                AND created_at < now() - interval '15 minutes')
$$;
REVOKE EXECUTE ON FUNCTION business_stats() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION business_stats() TO finops_app;
