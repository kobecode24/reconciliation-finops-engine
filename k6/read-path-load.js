// ═══════════════════════════════════════════════════════════════
//  k6 Read-Path Load Test — GET /batches + /transactions
//
//  Validates READ latency SLAs under sustained load:
//    P99 < 200ms for batch listing
//    P99 < 500ms for transaction listing (paginated)
//
//  Executor: constant-arrival-rate (open model)
//  Ensures consistent request rate regardless of backend latency.
//
//  Usage:
//    k6 run k6/read-path-load.js
//    k6 run k6/read-path-load.js --env BASE_URL=http://staging:8080
// ═══════════════════════════════════════════════════════════════

import http from 'k6/http';
import { check, fail, sleep } from 'k6';
import { Trend, Rate, Counter } from 'k6/metrics';

// ─── Custom Metrics ─────────────────────────────────────────────
const batchListLatency = new Trend('batch_list_ms');
const batchDetailLatency = new Trend('batch_detail_ms');
const txListLatency = new Trend('tx_list_ms');
const readSuccess = new Rate('read_success');
const totalReads = new Counter('total_reads');

// ─── Configuration ──────────────────────────────────────────────
const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const KEYCLOAK_URL = __ENV.KEYCLOAK_URL ||
    'http://localhost:8180/realms/finops/protocol/openid-connect/token';

// ─── Options ────────────────────────────────────────────────────
export const options = {
    scenarios: {
        // 200 VU constant-arrival-rate: simulates sustained read traffic
        read_steady: {
            executor: 'constant-arrival-rate',
            rate: 50,               // 50 iterations/second
            timeUnit: '1s',
            duration: '2m',
            preAllocatedVUs: 50,
            maxVUs: 200,
        },
    },

    discardResponseBodies: true,

    summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'],

    thresholds: {
        'batch_list_ms':   ['p(99)<200'],    // Batch listing P99 < 200ms
        'batch_detail_ms': ['p(99)<300'],    // Batch detail P99 < 300ms
        'tx_list_ms':      ['p(99)<500'],    // Transaction listing P99 < 500ms
        'read_success':    ['rate>0.95'],    // 95% success rate
        'http_req_failed': ['rate<0.05'],    // < 5% HTTP failures
    },

    setupTimeout: '3m',
};

// ─── Setup: Keycloak Auth Token ─────────────────────────────────
export function setup() {
    console.log('[read-path] Waiting for Keycloak...');
    const maxAttempts = 20;
    for (let i = 1; i <= maxAttempts; i++) {
        try {
            const hc = http.get(
                KEYCLOAK_URL.replace('/protocol/openid-connect/token', ''),
                { timeout: '5s' }
            );
            if (hc.status >= 200 && hc.status < 500) {
                console.log(`[read-path] Keycloak ready (attempt ${i})`);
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
    console.log('[read-path] Auth token acquired');

    // Fetch initial batch IDs for detail/transaction queries
    const token = JSON.parse(res.body).access_token;
    const batchesRes = http.get(`${BASE_URL}/api/v1/batches?status=COMPLETED&size=20`, {
        headers: { 'Authorization': `Bearer ${token}` },
        responseType: 'text',
    });

    let batchIds = [];
    try {
        const body = JSON.parse(batchesRes.body);
        batchIds = (body.content || []).map((b) => b.id);
    } catch (e) { /* no batches */ }

    console.log(`[read-path] Found ${batchIds.length} completed batches`);
    return { accessToken: token, batchIds };
}

// ─── VU Execution: Randomized Read Mix ──────────────────────────
export default function (data) {
    totalReads.add(1);

    const headers = {
        'Authorization': `Bearer ${data.accessToken}`,
        'Accept': 'application/json',
    };
    const reqOpts = { headers, timeout: '10s', responseType: 'text' };

    // Randomized read mix: 40% batch list, 30% batch detail, 30% transaction list
    const roll = Math.random();

    if (roll < 0.4 || data.batchIds.length === 0) {
        // ── Step A: GET /api/v1/batches (paginated listing) ────────
        const page = Math.floor(Math.random() * 5);
        const res = http.get(
            `${BASE_URL}/api/v1/batches?page=${page}&size=20`,
            reqOpts
        );
        batchListLatency.add(res.timings.waiting);

        if (!check(res, { 'Batch List 200': (r) => r.status === 200 })) {
            fail(`Batch list failed: ${res.status}`);
        }
        readSuccess.add(1);

    } else if (roll < 0.7) {
        // ── Step B: GET /api/v1/batches/:id (single batch detail) ──
        const batchId = data.batchIds[Math.floor(Math.random() * data.batchIds.length)];
        const res = http.get(
            `${BASE_URL}/api/v1/batches/${batchId}`,
            reqOpts
        );
        batchDetailLatency.add(res.timings.waiting);

        if (!check(res, { 'Batch Detail 200': (r) => r.status === 200 })) {
            fail(`Batch detail failed: ${res.status}`);
        }
        readSuccess.add(1);

    } else {
        // ── Step C: GET /api/v1/batches/:id/transactions (paginated) ─
        const batchId = data.batchIds[Math.floor(Math.random() * data.batchIds.length)];
        const res = http.get(
            `${BASE_URL}/api/v1/batches/${batchId}/transactions?page=0&size=100`,
            reqOpts
        );
        txListLatency.add(res.timings.waiting);

        if (!check(res, { 'Tx List 200': (r) => r.status === 200 })) {
            fail(`Tx list failed: ${res.status}`);
        }
        readSuccess.add(1);
    }
}

// ─── Summary Report ────────────────────────────────────────────
export function handleSummary(data) {
    const get = (name, key) => {
        try { return data.metrics[name].values[key]; } catch { return 0; }
    };

    const report = `
╔══════════════════════════════════════════════════════════════╗
║      FinOps Read-Path Load Test — SLA Validation            ║
║              200 VU · constant-arrival-rate                  ║
╠══════════════════════════════════════════════════════════════╣
║  Total Reads: ${get('total_reads', 'count')}
║  Success Rate: ${(get('read_success', 'rate') * 100).toFixed(1)}%
║  HTTP Failures: ${(get('http_req_failed', 'rate') * 100).toFixed(1)}%
║  ─────────────────────────────────────────────────────────  ║
║  Batch Listing (GET /batches):                              ║
║    Avg: ${get('batch_list_ms', 'avg').toFixed(0)}ms | P95: ${get('batch_list_ms', 'p(95)').toFixed(0)}ms | P99: ${get('batch_list_ms', 'p(99)').toFixed(0)}ms
║  Batch Detail (GET /batches/:id):                           ║
║    Avg: ${get('batch_detail_ms', 'avg').toFixed(0)}ms | P95: ${get('batch_detail_ms', 'p(95)').toFixed(0)}ms | P99: ${get('batch_detail_ms', 'p(99)').toFixed(0)}ms
║  Transaction List (GET /:id/transactions):                  ║
║    Avg: ${get('tx_list_ms', 'avg').toFixed(0)}ms | P95: ${get('tx_list_ms', 'p(95)').toFixed(0)}ms | P99: ${get('tx_list_ms', 'p(99)').toFixed(0)}ms
╚══════════════════════════════════════════════════════════════╝
`;

    return {
        'stdout': report,
        'read-path-results.json': JSON.stringify(data, null, 2),
    };
}
