#!/bin/bash
# Creates the database users of the services, or updates their passwords. Can run any number of times.
#
#   finops_app       the services. Owns no table, so row-level security applies to it. The
#                    migrations, which run as the owner, grant what it needs table by table.
#   finops_ai_agent  the part that asks the language model. Can only read, also only the current tenant.
set -euo pipefail

psql --set=ON_ERROR_STOP=1 --set=app="$APP_DB_PASSWORD" --set=ai="$AI_DB_PASSWORD" <<'SQL'
SELECT format('CREATE ROLE %I', name) FROM unnest(ARRAY['finops_app', 'finops_ai_agent']) AS name
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = name) \gexec

ALTER ROLE finops_app      LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE PASSWORD :'app';
ALTER ROLE finops_ai_agent LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE PASSWORD :'ai';

GRANT USAGE ON SCHEMA public TO finops_app, finops_ai_agent;

-- Other services share this database, so the model gets the tables it needs and no more
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM finops_ai_agent;
ALTER DEFAULT PRIVILEGES IN SCHEMA public REVOKE SELECT ON TABLES FROM finops_ai_agent;
ALTER DEFAULT PRIVILEGES IN SCHEMA public REVOKE SELECT ON SEQUENCES FROM finops_ai_agent;
SELECT format('GRANT SELECT ON %I TO finops_ai_agent', name)
FROM unnest(ARRAY['transactions', 'match_groups', 'match_group_members']) AS name
WHERE to_regclass(name) IS NOT NULL \gexec
SQL
echo "Database roles are ready"
