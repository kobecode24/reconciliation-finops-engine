--liquibase formatted sql

--changeset finops:025-unused-index
--comment: No query looks for the transactions of a match here, match_group_members has them. But every matched transaction had to be entered
DROP INDEX IF EXISTS idx_tx_group;

--changeset finops:025-party
--comment: The search for earlier decisions about a name read every transaction of all tenants. Only what is known to give nothing away may run before the check of the tenant, and that is not known about party_key(). With a stored column no function is needed
ALTER TABLE transactions ADD COLUMN party TEXT GENERATED ALWAYS AS (CASE WHEN side = 'BANK' THEN party_key(counterparty) END) STORED;
DROP INDEX idx_tx_party;
CREATE INDEX idx_tx_party ON transactions (tenant_id, party, row_id) WHERE party IS NOT NULL;
