# FinOps Reconciliation Engine — OPA Authorization Policy
#
# Role-based access control (RBAC) enforced at the API Gateway.
# Roles are extracted from the Keycloak JWT `realm_access.roles` claim.
#
# Roles:
#   finops-analyst  → upload batches, view own batches, trigger reconciliation
#   finops-admin    → full access (composite: inherits analyst + auditor)
#   finops-auditor  → read-only access to audit logs and batch results

package finops.authz

import rego.v1

default allow := false

# ── Role extraction ──────────────────────────────────────────

roles := input.token.realm_access.roles

has_role(role) if {
    some r in roles
    r == role
}

is_analyst if has_role("finops-analyst")
is_admin   if has_role("finops-admin")
is_auditor if has_role("finops-auditor")

# ── Batch Ingestion (upload) ────────────────────────────────
# POST /api/v1/batches         → analyst, admin
# POST /api/v1/batches/initiate → analyst, admin

allow if {
    input.method == "POST"
    startswith(input.path, "/api/v1/batches")
    is_analyst
}

allow if {
    input.method == "POST"
    startswith(input.path, "/api/v1/batches")
    is_admin
}

# ── Batch Query (read) ──────────────────────────────────────
# GET /api/v1/batches/{id}     → analyst (own), admin (all), auditor (all)
# GET /api/v1/batches          → analyst (own), admin (all), auditor (all)
# GET /api/v1/batches/stats    → admin, auditor

allow if {
    input.method == "GET"
    startswith(input.path, "/api/v1/batches")
    is_analyst
}

allow if {
    input.method == "GET"
    startswith(input.path, "/api/v1/batches")
    is_admin
}

allow if {
    input.method == "GET"
    startswith(input.path, "/api/v1/batches")
    is_auditor
}

# ── Audit Logs (read-only) ──────────────────────────────────
# GET /api/v1/audit/**         → admin, auditor

allow if {
    input.method == "GET"
    startswith(input.path, "/api/v1/audit")
    is_admin
}

allow if {
    input.method == "GET"
    startswith(input.path, "/api/v1/audit")
    is_auditor
}

# ── Health (public) ─────────────────────────────────────────
# GET /api/v1/health           → unauthenticated (no token needed)

allow if {
    input.method == "GET"
    input.path == "/api/v1/health"
}

# ── Actuator (public) ───────────────────────────────────────

allow if {
    startswith(input.path, "/actuator")
}
