-- ═══════════════════════════════════════════════════════════════
--  AI Agent Read-Only Role — PostgreSQL RBAC (Correction #16)
--  Execute as DBA (requires superuser/CREATE ROLE privileges).
--  NOT managed by Liquibase — separate infrastructure script.
-- ═══════════════════════════════════════════════════════════════
--
--  WHY: readOnly=true on HikariCP is a JDBC driver HINT, not a
--  security boundary. The driver sends SET SESSION CHARACTERISTICS
--  AS TRANSACTION READ ONLY, but the session user retains DML
--  privileges. A multi-statement prompt injection could override
--  this. True zero-trust requires RBAC at the database kernel level.
-- ═══════════════════════════════════════════════════════════════

-- 1. Create the role with LOGIN but NO superuser/createdb/createrole
CREATE ROLE finops_ai_agent LOGIN PASSWORD '${AI_DB_PASSWORD}';

-- 2. Grant minimal connection privileges
GRANT CONNECT ON DATABASE reconciliation_db TO finops_ai_agent;
GRANT USAGE ON SCHEMA public TO finops_ai_agent;

-- 3. Grant SELECT ONLY on tables the AI tools need
-- All INSERT, UPDATE, DELETE, TRUNCATE, DROP privileges are IMPLICITLY DENIED
GRANT SELECT ON transactions TO finops_ai_agent;

-- 4. Ensure future tables also grant SELECT to the AI agent
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT SELECT ON TABLES TO finops_ai_agent;

COMMENT ON ROLE finops_ai_agent IS 'Zero-trust role for AI agentic tools — SELECT-only (Correction #16)';
