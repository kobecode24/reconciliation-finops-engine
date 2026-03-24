# OPA Authorization Policy Tests
#
# Run: opa test opa/ -v

package finops.authz_test

import rego.v1
import data.finops.authz

# ── Helper: build input ────────────────────────────────────

mock_input(method, path, roles) := {
    "method": method,
    "path": path,
    "token": {
        "realm_access": {
            "roles": roles
        }
    }
}

# ── Analyst tests ──────────────────────────────────────────

test_analyst_can_upload if {
    authz.allow with input as mock_input("POST", "/api/v1/batches", ["finops-analyst"])
}

test_analyst_can_initiate_presigned if {
    authz.allow with input as mock_input("POST", "/api/v1/batches/initiate", ["finops-analyst"])
}

test_analyst_can_view_batches if {
    authz.allow with input as mock_input("GET", "/api/v1/batches", ["finops-analyst"])
}

test_analyst_can_view_single_batch if {
    authz.allow with input as mock_input("GET", "/api/v1/batches/550e8400-e29b-41d4-a716-446655440000", ["finops-analyst"])
}

test_analyst_cannot_view_audit if {
    not authz.allow with input as mock_input("GET", "/api/v1/audit", ["finops-analyst"])
}

# ── Admin tests ────────────────────────────────────────────

test_admin_can_upload if {
    authz.allow with input as mock_input("POST", "/api/v1/batches", ["finops-admin"])
}

test_admin_can_view_audit if {
    authz.allow with input as mock_input("GET", "/api/v1/audit", ["finops-admin"])
}

test_admin_can_view_batches if {
    authz.allow with input as mock_input("GET", "/api/v1/batches/stats", ["finops-admin"])
}

# ── Auditor tests ──────────────────────────────────────────

test_auditor_can_view_audit if {
    authz.allow with input as mock_input("GET", "/api/v1/audit", ["finops-auditor"])
}

test_auditor_can_view_batches if {
    authz.allow with input as mock_input("GET", "/api/v1/batches", ["finops-auditor"])
}

test_auditor_cannot_upload if {
    not authz.allow with input as mock_input("POST", "/api/v1/batches", ["finops-auditor"])
}

# ── Unauthenticated tests ─────────────────────────────────

test_health_is_public if {
    authz.allow with input as mock_input("GET", "/api/v1/health", [])
}

test_actuator_is_public if {
    authz.allow with input as mock_input("GET", "/actuator/health", [])
}

test_no_role_cannot_upload if {
    not authz.allow with input as mock_input("POST", "/api/v1/batches", [])
}

test_no_role_cannot_view_batches if {
    not authz.allow with input as mock_input("GET", "/api/v1/batches", [])
}
