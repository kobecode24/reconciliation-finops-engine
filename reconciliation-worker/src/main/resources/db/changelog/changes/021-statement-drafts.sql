--liquibase formatted sql

--changeset finops:021-statement-drafts
--comment: What was read from a PDF and what a person made of it, until and after the import
CREATE TABLE statement_drafts (
    batch_id     UUID         PRIMARY KEY REFERENCES reconciliation_batches (id),
    tenant_id    VARCHAR(63)  NOT NULL DEFAULT current_setting('app.tenant', true) CHECK (tenant_id <> ''),
    draft        JSONB        NOT NULL,
    reviewed     JSONB,
    reviewed_by  VARCHAR(255),
    reviewed_at  TIMESTAMPTZ,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
ALTER TABLE statement_drafts ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON statement_drafts USING (tenant_id = current_setting('app.tenant', true))
    WITH CHECK (tenant_id = current_setting('app.tenant', true));
GRANT SELECT, INSERT ON statement_drafts TO finops_app;
-- The draft itself stays as it was read
GRANT UPDATE (reviewed, reviewed_by, reviewed_at) ON statement_drafts TO finops_app;
