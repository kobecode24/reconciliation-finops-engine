#!/bin/bash
# ──────────────────────────────────────────────────────────────
# Keycloak Realm Setup Script (Idempotent)
#
# Purpose:  Configures the 'finops' realm via the Keycloak Admin
#           REST API. Runs after Keycloak is healthy — handles
#           BOTH fresh deployments AND existing instances.
#
# Why:      `--import-realm` skips if the realm already exists.
#           This script ensures scopes and mappers are always
#           configured correctly regardless of Keycloak state.
#
# Usage:    ./setup-realm.sh [KEYCLOAK_URL]
#           Default: http://keycloak:8080 (inside Docker network)
#
# DevOps:   Runs automatically via the 'keycloak-init' service
#           in docker-compose.yml. Fully idempotent — safe to
#           run N times without side effects.
#
# Changes from v1:
#   - jq replaces Python for JSON parsing (lightweight, no runtime)
#   - Token introspection replaces manual Base64URL JWT decoding
#   - Health probe targets management port 9000 (Quarkus default)
#   - All dependencies baked into Dockerfile.init (immutable image)
# ──────────────────────────────────────────────────────────────

set -euo pipefail

KC_URL="${1:-http://keycloak:8080}"
KC_MGMT_PORT="${KC_MGMT_PORT:-9000}"
KC_ADMIN="${KC_ADMIN_USER:-admin}"
KC_PASS="${KC_ADMIN_PASSWORD:-admin}"
REALM="finops"

# Extract hostname for management port health checks
KC_HOST=$(echo "${KC_URL}" | sed -E 's|https?://([^:/]+).*|\1|')
KC_MGMT_URL="http://${KC_HOST}:${KC_MGMT_PORT}"

echo "═══════════════════════════════════════════════════════"
echo "  Keycloak Realm Setup — ${REALM}"
echo "  API:    ${KC_URL}"
echo "  Health: ${KC_MGMT_URL}"
echo "═══════════════════════════════════════════════════════"

# ── 1. Wait for Keycloak to be ready ──────────────────────────
#    Probes the management port (9000) first, falls back to
#    primary HTTP port (8080) for start-dev compatibility.
echo ""
echo "⏳ Waiting for Keycloak to be ready..."
for i in $(seq 1 60); do
    # Try management port first (production), then primary (start-dev)
    if curl -sf "${KC_MGMT_URL}/health/ready" > /dev/null 2>&1; then
        echo "✅ Keycloak ready (management port ${KC_MGMT_PORT})"
        break
    elif curl -sf "${KC_URL}/health/ready" > /dev/null 2>&1; then
        echo "✅ Keycloak ready (primary port)"
        break
    fi
    if [ "$i" -eq 60 ]; then
        echo "❌ Keycloak not ready after 60 attempts — aborting"
        exit 1
    fi
    sleep 2
done

# ── 2. Obtain admin access token ─────────────────────────────
echo ""
echo "🔑 Authenticating as admin..."
TOKEN=$(curl -sf -X POST "${KC_URL}/realms/master/protocol/openid-connect/token" \
    -H "Content-Type: application/x-www-form-urlencoded" \
    -d "client_id=admin-cli" \
    -d "grant_type=password" \
    -d "username=${KC_ADMIN}" \
    -d "password=${KC_PASS}" \
    | jq -r '.access_token') \
    || { echo "❌ Failed to authenticate — check admin credentials"; exit 1; }

if [ -z "${TOKEN}" ] || [ "${TOKEN}" = "null" ]; then
    echo "❌ No access token received — aborting"
    exit 1
fi
echo "✅ Authenticated"

AUTH="Authorization: Bearer ${TOKEN}"

# ── 3. Find the 'basic' client scope ID ──────────────────────
echo ""
echo "🔍 Looking up 'basic' client scope..."
BASIC_SCOPE_ID=$(curl -sf -H "${AUTH}" \
    "${KC_URL}/admin/realms/${REALM}/client-scopes" \
    | jq -r '.[] | select(.name == "basic") | .id') || true

if [ -z "${BASIC_SCOPE_ID}" ] || [ "${BASIC_SCOPE_ID}" = "null" ]; then
    echo "⚠️  'basic' scope not found — skipping scope configuration."
    echo "   This is expected on very old realm imports."
    echo "   The realm-export.json handles this on fresh deploys."
else
    echo "✅ Found 'basic' scope: ${BASIC_SCOPE_ID}"

    # ── 4. Configure the Subject (sub) mapper toggles ─────────
    echo ""
    echo "🔧 Configuring Subject (sub) mapper in 'basic' scope..."

    SUB_MAPPER_ID=$(curl -sf -H "${AUTH}" \
        "${KC_URL}/admin/realms/${REALM}/client-scopes/${BASIC_SCOPE_ID}/protocol-mappers/models" \
        | jq -r '.[] | select(.name == "sub") | .id') || true

    if [ -n "${SUB_MAPPER_ID}" ] && [ "${SUB_MAPPER_ID}" != "null" ]; then
        # Fetch current mapper, update config toggles, PUT back
        curl -sf -H "${AUTH}" \
            "${KC_URL}/admin/realms/${REALM}/client-scopes/${BASIC_SCOPE_ID}/protocol-mappers/models/${SUB_MAPPER_ID}" \
            | jq '.config["access.token.claim"] = "true"
                 | .config["lightweight.claim"] = "true"
                 | .config["access.token.introspection.claim"] = "true"
                 | .config["id.token.claim"] = "true"' \
            | curl -sf -X PUT -H "${AUTH}" -H "Content-Type: application/json" \
                "${KC_URL}/admin/realms/${REALM}/client-scopes/${BASIC_SCOPE_ID}/protocol-mappers/models/${SUB_MAPPER_ID}" \
                -d @- > /dev/null

        echo "✅ Subject (sub) mapper configured:"
        echo "   ✔ Add to access token: ON"
        echo "   ✔ Add to lightweight access token: ON"
        echo "   ✔ Add to token introspection: ON"
        echo "   ✔ Add to ID token: ON"
    else
        echo "⚠️  'sub' mapper not found in 'basic' scope — skipping"
    fi

    # ── 5. Assign 'basic' scope to both clients ───────────────
    echo ""
    echo "📎 Assigning 'basic' scope to clients..."

    for CLIENT_ID_STR in "finops-api" "finops-dashboard"; do
        CLIENT_UUID=$(curl -sf -H "${AUTH}" \
            "${KC_URL}/admin/realms/${REALM}/clients?clientId=${CLIENT_ID_STR}" \
            | jq -r '.[0].id // empty') || true

        if [ -z "${CLIENT_UUID}" ]; then
            echo "   ⚠️  Client '${CLIENT_ID_STR}' not found — skipping"
            continue
        fi

        # Check if 'basic' is already assigned as a default scope
        ALREADY=$(curl -sf -H "${AUTH}" \
            "${KC_URL}/admin/realms/${REALM}/clients/${CLIENT_UUID}/default-client-scopes" \
            | jq -r --arg id "${BASIC_SCOPE_ID}" '.[] | select(.id == $id) | .id // empty') || true

        if [ -n "${ALREADY}" ]; then
            echo "   ✔ ${CLIENT_ID_STR}: 'basic' already assigned (idempotent)"
        else
            curl -sf -X PUT -H "${AUTH}" \
                "${KC_URL}/admin/realms/${REALM}/clients/${CLIENT_UUID}/default-client-scopes/${BASIC_SCOPE_ID}" \
                > /dev/null
            echo "   ✅ ${CLIENT_ID_STR}: 'basic' scope assigned as Default"
        fi
    done
fi

# ── 6. Verify token contains 'sub' claim ─────────────────────
#    Uses Keycloak's native /token/introspect endpoint instead of
#    manual Base64URL JWT decoding — server-side validated, no
#    padding math, no fragile string manipulation.
echo ""
echo "🧪 Verifying access token contains 'sub' claim..."

# Get a test token
TOKEN_RESPONSE=$(curl -sf -X POST "${KC_URL}/realms/${REALM}/protocol/openid-connect/token" \
    -H "Content-Type: application/x-www-form-urlencoded" \
    -d "client_id=finops-dashboard" \
    -d "grant_type=password" \
    -d "username=admin" \
    -d "password=admin123" \
    -d "scope=openid" 2>/dev/null) || true

TEST_TOKEN=$(echo "${TOKEN_RESPONSE}" | jq -r '.access_token // empty' 2>/dev/null) || true

if [ -n "${TEST_TOKEN}" ]; then
    # Introspect the token — Keycloak decodes and validates it server-side
    # finops-dashboard is a public client, so no client_secret needed
    INTROSPECT_RESPONSE=$(curl -sf -X POST \
        "${KC_URL}/realms/${REALM}/protocol/openid-connect/token/introspect" \
        -H "Content-Type: application/x-www-form-urlencoded" \
        -d "client_id=finops-dashboard" \
        -d "token=${TEST_TOKEN}" 2>/dev/null) || true

    if [ -n "${INTROSPECT_RESPONSE}" ]; then
        SUB_VALUE=$(echo "${INTROSPECT_RESPONSE}" | jq -r '.sub // empty')
        USERNAME=$(echo "${INTROSPECT_RESPONSE}" | jq -r '.preferred_username // empty')
        ACTIVE=$(echo "${INTROSPECT_RESPONSE}" | jq -r '.active // false')

        if [ "${ACTIVE}" = "true" ] && [ -n "${SUB_VALUE}" ]; then
            echo "✅ Token verification PASSED"
            echo "   active: ${ACTIVE}"
            echo "   sub: ${SUB_VALUE}"
            echo "   preferred_username: ${USERNAME}"
        elif [ "${ACTIVE}" = "true" ] && [ -z "${SUB_VALUE}" ]; then
            echo "❌ Token is ACTIVE but 'sub' claim is MISSING!"
            echo "   Check the 'basic' scope and Subject mapper configuration."
            exit 1
        else
            echo "⚠️  Token introspection returned active=false"
            echo "   This may indicate the finops-dashboard client needs"
            echo "   introspection permissions. The 'sub' claim may still"
            echo "   be present in the token — check via jwt.io."
        fi
    else
        echo "⚠️  Token introspection failed — skipping verification"
        echo "   (Public clients may not support introspection)"
    fi
else
    echo "⚠️  Could not obtain test token — skipping verification"
    echo "   (This is OK if test users haven't been created yet)"
fi

echo ""
echo "═══════════════════════════════════════════════════════"
echo "  ✅ Keycloak realm setup complete"
echo "═══════════════════════════════════════════════════════"
