--liquibase formatted sql

--changeset finops:020-party-key
--comment: The letters of a name on a bank statement. Shop, card and booking numbers change from payment to payment
CREATE FUNCTION party_key(name TEXT) RETURNS TEXT LANGUAGE sql IMMUTABLE PARALLEL SAFE
    RETURN regexp_replace(upper(name), '[^[:alpha:]]', '', 'g');
CREATE INDEX idx_tx_party ON transactions (tenant_id, party_key(counterparty)) WHERE side = 'BANK';

--changeset finops:020-ai-answers
--comment: An item stays open for several runs. As long as nothing about the question changes, the model is not asked again
CREATE TABLE ai_answers (
    tenant_id   VARCHAR(63)  NOT NULL DEFAULT current_setting('app.tenant', true) CHECK (tenant_id <> ''),
    question    CHAR(64)     NOT NULL,
    model       VARCHAR(100) NOT NULL,
    candidate   UUID,
    confidence  INT,
    reason      TEXT,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, question, model)
);
COMMENT ON COLUMN ai_answers.question IS 'SHA-256 of everything the model was told';
COMMENT ON COLUMN ai_answers.candidate IS 'NULL: the model found no partner or was not sure';
ALTER TABLE ai_answers ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ai_answers USING (tenant_id = current_setting('app.tenant', true))
    WITH CHECK (tenant_id = current_setting('app.tenant', true));
GRANT SELECT, INSERT, DELETE ON ai_answers TO finops_app;

--changeset finops:020-semantic-cache
--comment: Never worked: its query was not valid SQL
DROP TABLE semantic_cache;

--changeset finops:020-grants-model splitStatements:false
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'finops_ai_agent') THEN
        GRANT SELECT ON match_groups, match_group_members TO finops_ai_agent;
    END IF;
END
$$;
