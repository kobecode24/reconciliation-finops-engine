--liquibase formatted sql

--changeset finops:011-1 labels:phase4
--comment: FX Rate cache table — (Date, From, To) composite key for settlement-date rates
CREATE TABLE fx_rates (
    rate_date       DATE          NOT NULL,
    from_currency   VARCHAR(3)    NOT NULL,
    to_currency     VARCHAR(3)    NOT NULL,
    rate            DECIMAL(18,8) NOT NULL,
    source          VARCHAR(50)   NOT NULL DEFAULT 'ECB_FRANKFURTER',
    fetched_at      TIMESTAMP     NOT NULL DEFAULT NOW(),
    PRIMARY KEY (rate_date, from_currency, to_currency)
);

COMMENT ON TABLE fx_rates IS 'Immutable FX rate cache — auditors can verify which rate was used for each conversion';
COMMENT ON COLUMN fx_rates.rate IS 'ECB reference rate with 8 decimal places — NEVER use float/double';
COMMENT ON COLUMN fx_rates.rate_date IS 'Settlement date (NOT current date) — weekends/holidays auto-adjusted by Frankfurter API';

--changeset finops:011-2 labels:phase4
--comment: Reconciliation rules table for configurable tolerance-based matching
CREATE TABLE reconciliation_rules (
    id                          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name                        VARCHAR(100)   NOT NULL,
    amount_tolerance_percent    DECIMAL(5,2)   DEFAULT 0.00,
    amount_tolerance_absolute   DECIMAL(19,4)  DEFAULT 0.00,
    date_tolerance_days         INTEGER        DEFAULT 0,
    base_currency               VARCHAR(3)     DEFAULT 'USD',
    enabled                     BOOLEAN        DEFAULT TRUE,
    created_at                  TIMESTAMP      NOT NULL DEFAULT NOW(),
    updated_at                  TIMESTAMP      NOT NULL DEFAULT NOW()
);

COMMENT ON TABLE reconciliation_rules IS 'Configurable matching rules with amount and date tolerances';

-- Insert default rule
INSERT INTO reconciliation_rules (name, amount_tolerance_percent, amount_tolerance_absolute, date_tolerance_days, base_currency, enabled)
VALUES ('Default Rule', 0.50, 5.00, 2, 'USD', true);
