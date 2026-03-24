--liquibase formatted sql
--changeset finops:007-create-dead-letter-events

-- ═══════════════════════════════════════════════════════════════
--  Change 36: Dead Letter Events Persistence Table
--  Stores Kafka messages that exhausted all retry attempts.
--  Used by: DeadLetterHandler.java for persistence
--  Queried by: Dashboard for manual review and compliance audit
-- ═══════════════════════════════════════════════════════════════

CREATE TABLE IF NOT EXISTS dead_letter_events (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    batch_id       VARCHAR(255),
    original_topic VARCHAR(255),
    dlt_topic      VARCHAR(255) NOT NULL,
    error_message  TEXT,
    payload        JSONB,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Index for dashboard queries (filter by batch)
CREATE INDEX IF NOT EXISTS idx_dle_batch_id ON dead_letter_events(batch_id);

-- Index for time-range queries (compliance audit)
CREATE INDEX IF NOT EXISTS idx_dle_created_at ON dead_letter_events(created_at);
