--liquibase formatted sql

--changeset finops:012-1 labels:phase6
--comment: File processing registry — prevents duplicate ingestion via SHA-256 content hashing
CREATE TABLE processed_files (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    file_name       VARCHAR(500) NOT NULL,
    sha256_hash     VARCHAR(64)  NOT NULL UNIQUE,
    file_size_bytes BIGINT       NOT NULL,
    source          VARCHAR(100) NOT NULL DEFAULT 'SFTP',
    processed_at    TIMESTAMP    NOT NULL DEFAULT NOW(),
    batch_id        UUID         REFERENCES reconciliation_batches(id)
);

CREATE INDEX idx_processed_files_hash ON processed_files (sha256_hash);
CREATE INDEX idx_processed_files_name ON processed_files (file_name);

COMMENT ON TABLE processed_files IS 'File processing registry — prevents duplicate ingestion via SHA-256 content hashing';
COMMENT ON COLUMN processed_files.sha256_hash IS '64-char hex digest of file contents — unique constraint prevents double processing';
COMMENT ON COLUMN processed_files.source IS 'Ingestion channel: SFTP, HTTP_UPLOAD, S3_WATCH';

--rollback DROP TABLE processed_files;
