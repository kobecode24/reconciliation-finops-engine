#!/bin/bash
# ═══════════════════════════════════════════════════════════════════════════
#  FinOps — PostgreSQL Role Provisioning Script
#  Runs once at first PostgreSQL container boot (when postgres_data is empty).
#  Uses bash heredoc so ${ENV_VARS} are substituted by the shell BEFORE
#  being sent to psql — this is what enables password injection from Docker.
#
#  IMPORTANT: Must run "docker compose down --volumes" before "up -d" to
#             trigger this script. It is SILENTLY SKIPPED if the volume
#             already contains a database cluster.
# ═══════════════════════════════════════════════════════════════════════════
set -e

echo ">>> [00-init-roles] Provisioning finops_ai_agent role..."

psql -v ON_ERROR_STOP=1 \
     --username "${POSTGRES_USER}" \
     --dbname   "${POSTGRES_DB}" \
     <<-EOSQL

  -- ── Idempotent role creation (PL/pgSQL DO block) ─────────────────────────
  -- Checks pg_catalog.pg_roles before creating so re-running is safe.
  -- If the role already exists (e.g. partial volume), updates the password.
  DO \$\$
  BEGIN
    IF NOT EXISTS (
      SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'finops_ai_agent'
    ) THEN
      CREATE ROLE finops_ai_agent
        LOGIN
        PASSWORD '${AI_DB_PASSWORD}'
        NOCREATEDB
        NOCREATEROLE
        NOSUPERUSER;
      RAISE NOTICE 'Role finops_ai_agent CREATED';
    ELSE
      -- Role already exists — sync password in case the env var changed
      ALTER ROLE finops_ai_agent PASSWORD '${AI_DB_PASSWORD}';
      RAISE NOTICE 'Role finops_ai_agent already existed — password synced';
    END IF;
  END
  \$\$;

  -- ── Grant connection to the CORRECT database ──────────────────────────────
  -- Bug fixed: original script used "reconciliation_db" (wrong name).
  -- Actual database name comes from the POSTGRES_DB env var (= "finops").
  GRANT CONNECT ON DATABASE "${POSTGRES_DB}" TO finops_ai_agent;

  -- ── Schema access ─────────────────────────────────────────────────────────
  GRANT USAGE ON SCHEMA public TO finops_ai_agent;

  -- ── Existing tables: SELECT only (zero-trust read-only AI role) ──────────
  -- This covers tables that already exist at provisioning time.
  GRANT SELECT ON ALL TABLES   IN SCHEMA public TO finops_ai_agent;
  GRANT SELECT ON ALL SEQUENCES IN SCHEMA public TO finops_ai_agent;

  -- ── Future tables: ALTER DEFAULT PRIVILEGES ───────────────────────────────
  -- CRITICAL: Without this, ANY table added by future Liquibase migrations
  -- is inaccessible to finops_ai_agent — the GRANT ALL TABLES above only
  -- applies to tables that exist RIGHT NOW. This ensures forward compatibility.
  ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT SELECT ON TABLES    TO finops_ai_agent;
  ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT SELECT ON SEQUENCES TO finops_ai_agent;

EOSQL

echo ">>> [00-init-roles] finops_ai_agent role provisioned successfully."
