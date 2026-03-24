// ═══════════════════════════════════════════════════════════════
//  k6 Load Test — LOCAL DEVELOPMENT PROFILE
//  Ryzen 7 4800H (8c/16t) · 32GB RAM · WSL2 16GB
//
//  Safe limits: 20 VUs × 42MB = 840MB (well within 16GB WSL2 budget)
//  Executor: constant-arrival-rate (open model — guaranteed 5 rps)
//
//  Usage: k6 run k6/load-test-local.js
// ═══════════════════════════════════════════════════════════════

import http from 'k6/http';
import { check, fail, sleep } from 'k6';
import { Trend, Rate, Counter } from 'k6/metrics';

// ─── Custom Metrics (same as load-test.js) ──────────────────────
const gatewayInitLatency = new Trend('gateway_init_ms');
const storagePutLatency = new Trend('storage_put_ms');
const workflowConfirmLatency = new Trend('workflow_confirm_ms');
const uploadSuccess = new Rate('upload_success');
const totalUploads = new Counter('total_uploads');

// ─── Configuration ──────────────────────────────────────────────
const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const KEYCLOAK_URL = __ENV.KEYCLOAK_URL ||
    'http://localhost:8180/realms/finops/protocol/openid-connect/token';

const filename = 'synthetic-ledger.csv';
const payloadBuffer = open('./synthetic-ledger.csv', 'b');
const fixedSizeBytes = payloadBuffer.byteLength || 41499100;

// ─── Options (WSL2-Safe for Ryzen 7 4800H / 32GB) ──────────────
export const options = {
    scenarios: {
        // ── Open-model executor: constant request rate ──
        // Guarantees 5 iterations/second regardless of response time.
        // If backend slows down, k6 spawns more VUs (up to maxVUs).
        // Key advantage over ramping-vus: no thundering-herd amplification.
        // Reference: https://k6.io/docs/using-k6/scenarios/executors/constant-arrival-rate/
        local_steady: {
            executor: 'constant-arrival-rate',
            rate: 5,                // 5 iterations/second
            timeUnit: '1s',
            duration: '2m',
            preAllocatedVUs: 10,    // Start with 10 VUs
            maxVUs: 20,             // Never exceed 20 (20 × 42MB = 840MB)
        },
    },

    // ── Critical: Don't store response bodies in memory ──
    // Without this, each 200 OK response body is retained → memory leak.
    // At 20 VUs this saves ~840MB of response buffer allocations.
    discardResponseBodies: true,

    summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'],

    thresholds: {
        'gateway_init_ms': ['p(99)<1000'],       // Relaxed for local (vs 500ms prod)
        'workflow_confirm_ms': ['p(99)<3000'],    // Relaxed for local (vs 1000ms prod)
        'upload_success': ['rate>0.90'],          // 90% local (vs 95% prod)
        'http_req_failed': ['rate<0.10'],         // 10% local (vs 5% prod)
    },

    setupTimeout: '5m',
};

// ─── Setup (Keycloak readiness + auth token) ────────────────────
export function setup() {
    console.log('[local] Waiting for Keycloak to be ready...');
    const maxAttempts = 30;
    for (let i = 1; i <= maxAttempts; i++) {
        try {
            const hc = http.get(
                KEYCLOAK_URL.replace('/protocol/openid-connect/token', ''),
                { timeout: '5s' }
            );
            if (hc.status >= 200 && hc.status < 500) {
                console.log(`[local] Keycloak responded (attempt ${i}/${maxAttempts})`);
                break;
            }
        } catch (e) { /* Connection refused — Keycloak still starting */ }
        if (i === maxAttempts) {
            throw new Error(`[local] Keycloak not ready after ${maxAttempts} attempts`);
        }
        console.log(`[local] Keycloak not ready, retrying in 10s... (${i}/${maxAttempts})`);
        sleep(10);
    }

    console.log('[local] Acquiring Keycloak Auth Token...');
    // responseType: 'text' overrides the global discardResponseBodies:true
    // so we can actually read the token from the response body
    const res = http.post(KEYCLOAK_URL, {
        client_id: 'finops-dashboard',
        grant_type: 'password',
        username: 'admin',
        password: 'admin123',
        scope: 'openid profile email',
    }, { responseType: 'text' });
    if (res.status !== 200) {
        throw new Error(`[local] Keycloak Auth Failed: ${res.status} ${res.body}`);
    }
    console.log('[local] Auth Token Acquired!');
    return { accessToken: JSON.parse(res.body).access_token };
}

// ─── VU Execution (Secure 3-Step S3 Direct Architecture) ────────
export default function (data) {
    totalUploads.add(1);

    const authHeaders = {
        headers: {
            'Authorization': `Bearer ${data.accessToken}`,
            'Content-Type': 'application/json',
        },
        timeout: '30s',        // More generous timeout for local dev
        responseType: 'text',  // Override discardResponseBodies to read JSON body
    };

    // ─── Step 1: Initiate (Control Plane) ──────────────────────────
    const initPayload = JSON.stringify({
        filename: filename,
        sizeBytes: fixedSizeBytes,
        contentType: 'text/csv',
        sha256Checksum: 'UNSIGNED-PAYLOAD',
    });

    const initRes = http.post(`${BASE_URL}/api/v1/batches/initiate`, initPayload, authHeaders);
    gatewayInitLatency.add(initRes.timings.waiting);

    let presignedUrl;
    let batchId;
    try {
        const body = JSON.parse(initRes.body);
        presignedUrl = body.presignedUrl;
        batchId = body.batchId;
    } catch (e) { /* Suppress parsing errors on gateway timeouts */ }

    const initSuccess = check(initRes, {
        'Step 1: Initiate 200 OK': (r) => r.status === 200,
        'Step 1: Has pre-signed URL': () => presignedUrl !== undefined,
    });

    if (!initSuccess) {
        sleep(Math.random() * 2 + 1);
        fail(`Initiate failed: VU=${__VU}, status=${initRes.status}`);
    }

    // ─── Step 2: PUT to MinIO (Data Plane) ─────────────────────────
    const putRes = http.put(presignedUrl, payloadBuffer, {
        headers: {
            'Content-Type': 'text/csv',
            'x-amz-content-sha256': 'UNSIGNED-PAYLOAD',
        },
        timeout: '180s', // 3min for 42MB on local Docker network
    });
    storagePutLatency.add(putRes.timings.waiting);

    if (!check(putRes, { 'Step 2: MinIO 200 OK': (r) => r.status === 200 })) {
        sleep(Math.random() * 2 + 1);
        fail(`MinIO PUT failed: VU=${__VU}, status=${putRes.status} body=${putRes.body}`);
    }

    // ─── Step 3: Confirm (Workflow Plane) ──────────────────────────
    const confirmRes = http.post(
        `${BASE_URL}/api/v1/batches/${batchId}/confirm`, null, authHeaders
    );
    workflowConfirmLatency.add(confirmRes.timings.waiting);

    const confirmSuccess = check(confirmRes, {
        'Step 3: Confirm 200/202 OK': (r) => [200, 202].includes(r.status),
    });

    // No explicit sleep needed — constant-arrival-rate executor controls pacing.
    // Adding sleep here would waste VU capacity without increasing throughput.

    if (!confirmSuccess) {
        fail(`Confirm failed: VU=${__VU}, status=${confirmRes.status}`);
    }

    uploadSuccess.add(1);
}

// ─── Summary Report ────────────────────────────────────────────
export function handleSummary(data) {
    const get = (name, key) => {
        try { return data.metrics[name].values[key]; } catch { return 0; }
    };

    const report = `
╔══════════════════════════════════════════════════════════════╗
║      FinOps Reconciliation Engine — LOCAL Dev Load Test      ║
║              Ryzen 7 4800H · 32GB · WSL2 16GB               ║
╠══════════════════════════════════════════════════════════════╣
║  Total Uploads: ${get('total_uploads', 'count')}
║  Success Rate:  ${(get('upload_success', 'rate') * 100).toFixed(1)}%
║  HTTP Failures: ${(get('http_req_failed', 'rate') * 100).toFixed(1)}%
║  ───────────────────────────────────────────────────────── ║
║  Gateway Init (Step 1):                                     ║
║    Avg: ${get('gateway_init_ms', 'avg').toFixed(0)}ms | P95: ${get('gateway_init_ms', 'p(95)').toFixed(0)}ms | P99: ${get('gateway_init_ms', 'p(99)').toFixed(0)}ms
║  MinIO PUT (Step 2):                                        ║
║    Avg: ${get('storage_put_ms', 'avg').toFixed(0)}ms | P95: ${get('storage_put_ms', 'p(95)').toFixed(0)}ms | P99: ${get('storage_put_ms', 'p(99)').toFixed(0)}ms
║  Workflow Confirm (Step 3):                                 ║
║    Avg: ${get('workflow_confirm_ms', 'avg').toFixed(0)}ms | P95: ${get('workflow_confirm_ms', 'p(95)').toFixed(0)}ms | P99: ${get('workflow_confirm_ms', 'p(99)').toFixed(0)}ms
╚══════════════════════════════════════════════════════════════╝
`;

    return {
        'stdout': report,
        'load-test-results-local.json': JSON.stringify(data, null, 2),
    };
}
