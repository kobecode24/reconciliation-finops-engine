-- liquibase formatted sql

-- ═══════════════════════════════════════════════════════════════
--  001 — Reconciliation Batches
--  Tracks batch upload lifecycle: PENDING → PROCESSING → COMPLETED
-- ═══════════════════════════════════════════════════════════════

-- changeset finops-team:001-create-batches
CREATE TABLE reconciliation_batches (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    file_name       VARCHAR(255) NOT NULL,
    file_path       VARCHAR(500) NOT NULL,
    file_type       VARCHAR(10)  NOT NULL DEFAULT 'CSV',
    file_size_bytes BIGINT,
    status          VARCHAR(50)  NOT NULL DEFAULT 'PENDING',
    total_records   INTEGER,
    matched_records INTEGER      DEFAULT 0,
    unmatched_records INTEGER    DEFAULT 0,
    discrepancies   INTEGER      DEFAULT 0,
    uploaded_by     VARCHAR(255) NOT NULL,
    started_at      TIMESTAMP WITH TIME ZONE,
    completed_at    TIMESTAMP WITH TIME ZONE,
    error_message   TEXT,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

COMMENT ON TABLE reconciliation_batches IS 'Tracks reconciliation batch uploads and processing lifecycle';
COMMENT ON COLUMN reconciliation_batches.file_path IS 'MinIO S3 object key (Claim-Check pattern)';
COMMENT ON COLUMN reconciliation_batches.status IS 'PENDING → VALIDATING → PROCESSING → MATCHED → COMPLETED → FAILED';
COMMENT ON COLUMN reconciliation_batches.uploaded_by IS 'Keycloak subject (JWT sub claim)';

CREATE INDEX idx_batches_status ON reconciliation_batches(status);
CREATE INDEX idx_batches_uploaded_by ON reconciliation_batches(uploaded_by);
CREATE INDEX idx_batches_created_at ON reconciliation_batches(created_at DESC);

-- rollback DROP TABLE IF EXISTS reconciliation_batches CASCADE;
