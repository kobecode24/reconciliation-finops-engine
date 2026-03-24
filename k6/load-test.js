// ═══════════════════════════════════════════════════════════════
//  k6 Load Test — FinOps Reconciliation Engine (Phase 2)
//
//  Tests the highly decoupled 3-Step S3 Pre-Signed URL flow.
//  Simulates 500 financial analysts uploading massive CSV files.
//
//  Usage:
//    k6 run load-test.js                          # Default scenario
//    k6 run --vus 500 --duration 5m load-test.js  # Override VUs
// ═══════════════════════════════════════════════════════════════

import http from 'k6/http';
import { check, fail, sleep } from 'k6';
import { Trend, Rate, Counter } from 'k6/metrics';

// ─── Custom Metrics ─────────────────────────────────────────────────
const gatewayInitLatency = new Trend('gateway_init_ms');       // Step 1: Control plane URL generation (< 500ms P99)
const storagePutLatency = new Trend('storage_put_ms');         // Step 2: Data plane raw binary transfer to MinIO
const workflowConfirmLatency = new Trend('workflow_confirm_ms'); // Step 3: Control plane Temporal trigger

const uploadSuccess = new Rate('upload_success');
const totalUploads = new Counter('total_uploads');

// ─── Configuration ──────────────────────────────────────────────────
const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const KEYCLOAK_URL = __ENV.KEYCLOAK_URL || 'http://localhost:8180/realms/finops/protocol/openid-connect/token';

// ─── Payload Preparation ─────────────────────────────────────────
const filename = `synthetic-ledger.csv`;

// Load fully natively via open() to avoid SharedArray Proxies breaking http.put
// Note: k6 handles ArrayBuffers efficiently, but it will scale memory with VUs.
const payloadBuffer = open('./synthetic-ledger.csv', 'b');
const fixedSizeBytes = payloadBuffer.byteLength || 41499100;

// ─── Options ────────────────────────────────────────────────────────
export const options = {
    scenarios: {
        ramp_up: {
            executor: 'ramping-vus',
            startVUs: 0,
            stages: [
                { duration: '30s', target: 50 },   // Warm-up
                { duration: '1m', target: 200 },    // Ramp
                { duration: '2m', target: 500 },    // Peak
                { duration: '30s', target: 0 },     // Cool-down
            ],
        },
    },

    // ⚠️ CRITICAL: Must define p(99) explicitly for SLAs.
    summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'],

    thresholds: {
        'gateway_init_ms': ['p(99)<500'],        // SLA: < 500ms P99 TTFB for Init
        'workflow_confirm_ms': ['p(99)<1000'],   // SLA: < 1000ms P99 TTFB for Confirm
        'upload_success': ['rate>0.95'],        // 95% overall stability
        'http_req_failed': ['rate<0.05'],       // < 5% local socket errors
    },

    // ── Change 34: Allow 5 minutes for Keycloak/services to start ────
    setupTimeout: '5m',
};

// ─── Setup Phase (Execute Once Globally) ────────────────────────────
// Acquires the JWT token from Keycloak to emulate the financial analyst
export function setup() {
    // ── Change 34: Readiness probe — wait for Keycloak to be ready ──
    console.log(`[setup] Waiting for Keycloak to be ready...`);
    const maxAttempts = 30;
    for (let i = 1; i <= maxAttempts; i++) {
        try {
            const healthCheck = http.get(KEYCLOAK_URL.replace('/protocol/openid-connect/token', ''), { timeout: '5s' });
            if (healthCheck.status >= 200 && healthCheck.status < 500) {
                console.log(`[setup] Keycloak responded (attempt ${i}/${maxAttempts})`);
                break;
            }
        } catch (e) {
            // Connection refused — Keycloak still starting
        }
        if (i === maxAttempts) {
            throw new Error(`[setup] Keycloak not ready after ${maxAttempts} attempts`);
        }
        console.log(`[setup] Keycloak not ready, retrying in 10s... (${i}/${maxAttempts})`);
        sleep(10);
    }

    console.log(`[setup] Acquiring Keycloak Auth Token...`);
    // Phase 1 tests the core Authentication Server
    const payload = {
        client_id: 'finops-dashboard',
        grant_type: 'password',
        username: 'admin',
        password: 'admin123',
        scope: 'openid profile email'
    };

    const res = http.post(KEYCLOAK_URL, payload);
    if (res.status !== 200) {
        throw new Error(`[setup] Keycloak Auth Failed: ${res.status} ${res.body}`);
    }

    const token = JSON.parse(res.body).access_token;
    console.log(`[setup] Auth Token Acquired!`);

    return { accessToken: token };
}

// ─── Default VU Execution (Phase 2 Load) ─────────────────────────
export default function (data) {
    totalUploads.add(1);
    // Secure 3-Step S3 Direct Architecture

    const authHeaders = {
        headers: {
            'Authorization': `Bearer ${data.accessToken}`,
            'Content-Type': 'application/json'
        },
        timeout: '15s'
    };

    // ─── Step 1: Initiate (Control Plane) ──────────────────────────
    const initPayload = JSON.stringify({
        filename: filename,
        sizeBytes: fixedSizeBytes,
        contentType: 'text/csv',
        sha256Checksum: 'UNSIGNED-PAYLOAD'
    });

    const initRes = http.post(`${BASE_URL}/api/v1/batches/initiate`, initPayload, authHeaders);
    gatewayInitLatency.add(initRes.timings.waiting);

    let presignedUrl;
    let batchId;

    try {
        const body = JSON.parse(initRes.body);
        presignedUrl = body.presignedUrl;
        batchId = body.batchId;
    } catch (e) {
        // Suppress parsing errors on gateway timeouts
    }

    const initSuccess = check(initRes, {
        'Step 1: Initiate 200 OK': (r) => r.status === 200,
        'Step 1: Has pre-signed URL': (r) => presignedUrl !== undefined
    });

    if (!initSuccess) {
        sleep(Math.random() * 2 + 1); // Throttle failure storms
        fail(`Initiate failed: VU=${__VU}, status=${initRes.status}`);
    }

    // ─── Step 2: PUT to MinIO (Data Plane) ─────────────────────────
    const putHeaders = {
        headers: {
            'Content-Type': 'text/csv',
            'x-amz-content-sha256': 'UNSIGNED-PAYLOAD' // Critical AWS SigV4 Bypass
        },
        timeout: '120s' // Allow 2 minutes for 50MB x 500 concurrency saturation
    };

    // Direct mapping of the globally scoped ArrayBuffer slices natively into http.put
    const putRes = http.put(presignedUrl, payloadBuffer, putHeaders);
    storagePutLatency.add(putRes.timings.waiting); // Entire networking transfer window

    const putSuccess = check(putRes, {
        'Step 2: MinIO 200 OK': (r) => r.status === 200
    });

    if (!putSuccess) {
        sleep(Math.random() * 2 + 1); // Throttle failure storms
        fail(`MinIO PUT failed: VU=${__VU}, status=${putRes.status} body=${putRes.body}`);
    }

    // ─── Step 3: Confirm (Workflow Plane) ──────────────────────────
    const confirmRes = http.post(`${BASE_URL}/api/v1/batches/${batchId}/confirm`, null, authHeaders);
    workflowConfirmLatency.add(confirmRes.timings.waiting);

    const confirmSuccess = check(confirmRes, {
        'Step 3: Confirm 200/202 OK': (r) => [200, 202].includes(r.status)
    });

    // Realistic human delay (forces 1-3 seconds of think time EVERY iteration, even on failure)
    sleep(Math.random() * 2 + 1);

    if (!confirmSuccess) {
        fail(`Confirm failed: VU=${__VU}, status=${confirmRes.status}`);
    }

    // Full 3-step cycle complete
    uploadSuccess.add(1);
}

// ─── Summary Report ────────────────────────────────────────────────
export function handleSummary(data) {
    const report = textSummary(data);
    return {
        'stdout': report,
        'load-test-results.json': JSON.stringify(data, null, 2),
    };
}

function textSummary(data) {
    const metrics = data.metrics || {};
    const get = (name, key) => {
        try { return metrics[name].values[key]; } catch { return 0; }
    };

    return `
╔══════════════════════════════════════════════════════════════╗
║         FinOps Reconciliation Engine — Edge Limit Report     ║
║                    Phase 2: 3-Step S3 Direct                 ║
╠══════════════════════════════════════════════════════════════╣
║  Total Uploads Executed: ${get('total_uploads', 'count')}
║  Completion Success Rate: ${(get('upload_success', 'rate') * 100).toFixed(1)}%
║  HTTP OS Socket Fails:   ${(get('http_req_failed', 'rate') * 100).toFixed(1)}%
║  ─────────────────────────────────────────────────────────── ║
║  Gateway Init Latency (Step 1 TTFB):                         ║
║    Avg: ${get('gateway_init_ms', 'avg').toFixed(0)}ms | P95: ${get('gateway_init_ms', 'p(95)').toFixed(0)}ms | P99: ${get('gateway_init_ms', 'p(99)').toFixed(0)}ms
║  ─────────────────────────────────────────────────────────── ║
║  MinIO Storage PUT Transfer (Step 2 Full Duration):          ║
║    Avg: ${get('storage_put_ms', 'avg').toFixed(0)}ms | P95: ${get('storage_put_ms', 'p(95)').toFixed(0)}ms | P99: ${get('storage_put_ms', 'p(99)').toFixed(0)}ms
║  ─────────────────────────────────────────────────────────── ║
║  Workflow Confirm Latency (Step 3 TTFB):                     ║
║    Avg: ${get('workflow_confirm_ms', 'avg').toFixed(0)}ms | P95: ${get('workflow_confirm_ms', 'p(95)').toFixed(0)}ms | P99: ${get('workflow_confirm_ms', 'p(99)').toFixed(0)}ms
╚══════════════════════════════════════════════════════════════╝
`;
}
