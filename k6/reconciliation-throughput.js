// ═══════════════════════════════════════════════════════════════
//  k6 Reconciliation Throughput Test — Full Pipeline Latency
//
//  Validates the end-to-end reconciliation pipeline under load:
//    POST /batches/initiate → PUT presigned URL → POST /confirm →
//    Poll for workflow completion (COMPLETED status)
//
//  Measures:
//    - Initiate latency (API Gateway → MinIO ticket)
//    - Storage PUT latency (direct MinIO upload)
//    - Confirm latency (trigger Temporal workflow)
//    - End-to-end pipeline time (initiate → COMPLETED)
//
//  Executor: ramping-arrival-rate
//    Ramps from 1 rps → 10 rps over 3 minutes to find breakpoints.
//
//  Usage:
//    k6 run k6/reconciliation-throughput.js
//    k6 run k6/reconciliation-throughput.js --env BASE_URL=http://staging:8080
// ═══════════════════════════════════════════════════════════════

import http from 'k6/http';
import { check, fail, sleep } from 'k6';
import { Trend, Rate, Counter } from 'k6/metrics';

// ─── Custom Metrics ─────────────────────────────────────────────
const initiateLatency = new Trend('pipeline_initiate_ms');
const storagePutLatency = new Trend('pipeline_storage_put_ms');
const confirmLatency = new Trend('pipeline_confirm_ms');
const e2eLatency = new Trend('pipeline_e2e_ms');
const workflowCompleted = new Rate('workflow_completed');
const pipelineSuccess = new Rate('pipeline_success');
const totalPipelines = new Counter('total_pipelines');

// ─── Configuration ──────────────────────────────────────────────
const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const KEYCLOAK_URL = __ENV.KEYCLOAK_URL ||
    'http://localhost:8180/realms/finops/protocol/openid-connect/token';
const POLL_INTERVAL_MS = 2000;
const MAX_POLL_ATTEMPTS = 30; // 30 × 2s = 60s max wait for workflow

// ─── Options ────────────────────────────────────────────────────
export const options = {
    scenarios: {
        // Ramping arrival rate: gradually increase concurrent batch ingestion
        throughput_ramp: {
            executor: 'ramping-arrival-rate',
            startRate: 1,
            timeUnit: '1s',
            preAllocatedVUs: 10,
            maxVUs: 50,
            stages: [
                { target: 2, duration: '30s' },   // Warm-up: 1→2 rps
                { target: 5, duration: '1m' },     // Steady: 2→5 rps
                { target: 10, duration: '1m' },    // Stress: 5→10 rps
                { target: 1, duration: '30s' },    // Cool-down: 10→1 rps
            ],
        },
    },

    // Response bodies needed for JSON parsing
    discardResponseBodies: false,

    summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'],

    thresholds: {
        'pipeline_initiate_ms':    ['p(99)<1000'],   // Initiate P99 < 1s
        'pipeline_confirm_ms':     ['p(99)<2000'],   // Confirm P99 < 2s
        'pipeline_e2e_ms':         ['p(95)<30000'],  // E2E P95 < 30s
        'pipeline_success':        ['rate>0.85'],    // 85% pipeline success
        'workflow_completed':      ['rate>0.80'],    // 80% workflows complete
        'http_req_failed':         ['rate<0.15'],    // < 15% HTTP failures
    },

    setupTimeout: '5m',
};

// ─── Inline CSV Generator ───────────────────────────────────────
function generateCsv(vuId, iteration) {
    const rows = [];
    rows.push('source_type,transaction_ref,amount,currency,transaction_date,counterparty,description');
    const batchSize = 5 + Math.floor(Math.random() * 10); // 5-14 rows per batch
    for (let i = 0; i < batchSize; i++) {
        const ref = `K6-VU${vuId}-IT${iteration}-TX${i}-${Date.now()}`;
        const amount = (Math.random() * 50000 + 100).toFixed(2);
        const currencies = ['USD', 'EUR', 'GBP', 'JPY', 'CHF'];
        const currency = currencies[Math.floor(Math.random() * currencies.length)];
        const date = '2026-04-01';
        rows.push(`SYSTEM,${ref},${amount},${currency},${date},COUNTERPARTY-${i},k6 throughput test`);
    }
    return rows.join('\n');
}

// ─── Setup: Auth Token ──────────────────────────────────────────
export function setup() {
    console.log('[throughput] Waiting for Keycloak...');
    const maxAttempts = 20;
    for (let i = 1; i <= maxAttempts; i++) {
        try {
            const hc = http.get(
                KEYCLOAK_URL.replace('/protocol/openid-connect/token', ''),
                { timeout: '5s' }
            );
            if (hc.status >= 200 && hc.status < 500) {
                console.log(`[throughput] Keycloak ready (attempt ${i})`);
                break;
            }
        } catch (e) { /* retry */ }
        if (i === maxAttempts) throw new Error('Keycloak not ready');
        sleep(5);
    }

    const res = http.post(KEYCLOAK_URL, {
        client_id: 'finops-dashboard',
        grant_type: 'password',
        username: 'admin',
        password: 'admin123',
        scope: 'openid profile email',
    }, { responseType: 'text' });

    if (res.status !== 200) {
        throw new Error(`Auth failed: ${res.status} ${res.body}`);
    }
    console.log('[throughput] Auth token acquired');
    return { accessToken: JSON.parse(res.body).access_token };
}

// ─── VU Execution: Full Pipeline ────────────────────────────────
export default function (data) {
    totalPipelines.add(1);
    const pipelineStart = Date.now();

    const authHeaders = {
        headers: {
            'Authorization': `Bearer ${data.accessToken}`,
            'Content-Type': 'application/json',
        },
        timeout: '30s',
    };

    // Generate unique CSV for this VU/iteration
    const csv = generateCsv(__VU, __ITER);
    const csvBuffer = new Uint8Array(Array.from(csv).map(c => c.charCodeAt(0)));

    // ── Step 1: Initiate ────────────────────────────────────────
    const initPayload = JSON.stringify({
        filename: `k6-throughput-vu${__VU}-it${__ITER}.csv`,
        sizeBytes: csvBuffer.byteLength,
        contentType: 'text/csv',
        sha256Checksum: 'UNSIGNED-PAYLOAD',
    });

    const initRes = http.post(`${BASE_URL}/api/v1/batches/initiate`, initPayload, authHeaders);
    initiateLatency.add(initRes.timings.waiting);

    let presignedUrl, batchId;
    try {
        const body = JSON.parse(initRes.body);
        presignedUrl = body.presignedUrl;
        batchId = body.batchId;
    } catch (e) { /* parse error */ }

    if (!check(initRes, {
        'Step 1: Initiate 200': (r) => r.status === 200,
        'Step 1: Has presignedUrl': () => !!presignedUrl,
        'Step 1: Has batchId': () => !!batchId,
    })) {
        sleep(Math.random() * 2);
        fail(`Initiate failed: VU=${__VU}, status=${initRes.status}`);
    }

    // ── Step 2: PUT to MinIO ────────────────────────────────────
    const putRes = http.put(presignedUrl, csvBuffer.buffer, {
        headers: {
            'Content-Type': 'text/csv',
            'x-amz-content-sha256': 'UNSIGNED-PAYLOAD',
        },
        timeout: '60s',
    });
    storagePutLatency.add(putRes.timings.waiting);

    if (!check(putRes, { 'Step 2: MinIO PUT 200': (r) => r.status === 200 })) {
        sleep(Math.random() * 2);
        fail(`MinIO PUT failed: VU=${__VU}, status=${putRes.status}`);
    }

    // ── Step 3: Confirm (trigger Temporal workflow) ─────────────
    const confirmRes = http.post(
        `${BASE_URL}/api/v1/batches/${batchId}/confirm`, null, authHeaders
    );
    confirmLatency.add(confirmRes.timings.waiting);

    if (!check(confirmRes, {
        'Step 3: Confirm 200/202': (r) => [200, 202].includes(r.status),
    })) {
        sleep(Math.random() * 2);
        fail(`Confirm failed: VU=${__VU}, status=${confirmRes.status}`);
    }

    // ── Step 4: Poll for workflow completion ────────────────────
    let completed = false;
    for (let attempt = 0; attempt < MAX_POLL_ATTEMPTS; attempt++) {
        sleep(POLL_INTERVAL_MS / 1000);

        const pollRes = http.get(`${BASE_URL}/api/v1/batches/${batchId}`, {
            headers: { 'Authorization': `Bearer ${data.accessToken}` },
            timeout: '10s',
        });

        if (pollRes.status === 200) {
            try {
                const batch = JSON.parse(pollRes.body);
                if (batch.status === 'COMPLETED' || batch.status === 'FAILED') {
                    completed = batch.status === 'COMPLETED';
                    break;
                }
            } catch (e) { /* parse error — retry */ }
        }
    }

    const e2eDuration = Date.now() - pipelineStart;
    e2eLatency.add(e2eDuration);
    workflowCompleted.add(completed ? 1 : 0);

    if (completed) {
        pipelineSuccess.add(1);
    } else {
        pipelineSuccess.add(0);
    }
}

// ─── Summary Report ────────────────────────────────────────────
export function handleSummary(data) {
    const get = (name, key) => {
        try { return data.metrics[name].values[key]; } catch { return 0; }
    };

    const report = `
╔══════════════════════════════════════════════════════════════╗
║  FinOps Reconciliation Throughput — Pipeline Latency Test   ║
║        ramping-arrival-rate: 1→10 rps over 3 minutes        ║
╠══════════════════════════════════════════════════════════════╣
║  Total Pipelines: ${get('total_pipelines', 'count')}
║  Pipeline Success: ${(get('pipeline_success', 'rate') * 100).toFixed(1)}%
║  Workflow Completed: ${(get('workflow_completed', 'rate') * 100).toFixed(1)}%
║  ─────────────────────────────────────────────────────────  ║
║  Initiate (Step 1 — API Gateway):                           ║
║    Avg: ${get('pipeline_initiate_ms', 'avg').toFixed(0)}ms | P95: ${get('pipeline_initiate_ms', 'p(95)').toFixed(0)}ms | P99: ${get('pipeline_initiate_ms', 'p(99)').toFixed(0)}ms
║  Storage PUT (Step 2 — MinIO):                              ║
║    Avg: ${get('pipeline_storage_put_ms', 'avg').toFixed(0)}ms | P95: ${get('pipeline_storage_put_ms', 'p(95)').toFixed(0)}ms | P99: ${get('pipeline_storage_put_ms', 'p(99)').toFixed(0)}ms
║  Confirm (Step 3 — Temporal trigger):                       ║
║    Avg: ${get('pipeline_confirm_ms', 'avg').toFixed(0)}ms | P95: ${get('pipeline_confirm_ms', 'p(95)').toFixed(0)}ms | P99: ${get('pipeline_confirm_ms', 'p(99)').toFixed(0)}ms
║  End-to-End Pipeline (initiate → COMPLETED):                ║
║    Avg: ${(get('pipeline_e2e_ms', 'avg') / 1000).toFixed(1)}s | P95: ${(get('pipeline_e2e_ms', 'p(95)') / 1000).toFixed(1)}s | P99: ${(get('pipeline_e2e_ms', 'p(99)') / 1000).toFixed(1)}s
╚══════════════════════════════════════════════════════════════╝
`;

    return {
        'stdout': report,
        'reconciliation-throughput-results.json': JSON.stringify(data, null, 2),
    };
}
