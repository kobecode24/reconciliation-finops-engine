--liquibase formatted sql
--changeset finops:008-create-outbox-archive

-- ═══════════════════════════════════════════════════════════════
--  Change 38: Outbox Archive Table
--  Archives successfully published outbox events before physical DELETE.
--  Provides compliance audit trail for published events.
--  Partitioned by created_at for efficient time-range querying.
-- ═══════════════════════════════════════════════════════════════

CREATE TABLE IF NOT EXISTS outbox_archive (
    id             UUID NOT NULL,
    aggregate_type VARCHAR(255),
    aggregate_id   UUID,
    event_type     VARCHAR(255),
    payload        JSONB,
    status         VARCHAR(32),
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    sent_at        TIMESTAMP WITH TIME ZONE,
    archived_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    retry_count    INTEGER DEFAULT 0,
    last_error     TEXT
);

-- Per-month partitioning-ready index for time-range queries
CREATE INDEX IF NOT EXISTS idx_outbox_archive_created ON outbox_archive(created_at);

-- Index for aggregate lookup (trace all events for a specific batch)
CREATE INDEX IF NOT EXISTS idx_outbox_archive_aggregate ON outbox_archive(aggregate_id);
