-- ═══════════════════════════════════════════════════════════════
--  Testcontainers Init Script — RBAC for AI Zero-Trust Tests
--  This script runs as the superuser ('test') during container
--  initialization, BEFORE Liquibase migrations run.
--
--  It provisions the 'finops_ai_agent' role with SELECT-only
--  privileges, mirroring production's 010-create-ai-agent-role.sql.
-- ═══════════════════════════════════════════════════════════════

-- 1. Create the restricted role (same as production)
CREATE ROLE finops_ai_agent LOGIN PASSWORD 'test_ai_secret';

-- 2. Grant minimal connection privileges
GRANT CONNECT ON DATABASE finops_test TO finops_ai_agent;
GRANT USAGE ON SCHEMA public TO finops_ai_agent;

-- 3. Grant SELECT ONLY on ALL existing tables
GRANT SELECT ON ALL TABLES IN SCHEMA public TO finops_ai_agent;

-- 4. Future-proof: auto-grant SELECT on any tables created later
--    (by Liquibase migrations that run AFTER this init script)
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT SELECT ON TABLES TO finops_ai_agent;

-- 5. Explicitly revoke DDL privileges (defense in depth)
REVOKE CREATE ON SCHEMA public FROM finops_ai_agent;
