--liquibase formatted sql

--changeset finops:023-unused-indexes
--comment: No query uses them, but every changed transaction had to update them. Without them the matching writes several times faster
DROP INDEX IF EXISTS idx_transactions_ref;
DROP INDEX IF EXISTS idx_transactions_amount_date;
DROP INDEX IF EXISTS idx_transactions_raw_data;
DROP INDEX IF EXISTS idx_tx_valid_range;
DROP INDEX IF EXISTS idx_tx_system_range;
DROP INDEX IF EXISTS idx_tx_current;
