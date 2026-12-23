// What 500 people do at the same time: look at the dashboard, at reconciliations and at open items, and now
// and then upload a file (every 200th step, for 500 people about 2,000 files an hour). Each waits 1 to 5 seconds
// between two pages.
//
//   python3 k6/prepare.py && k6 run k6/api-load.js            (VUS=500 DURATION=2m)
import http from 'k6/http'
import { check, sleep } from 'k6'
import { SharedArray } from 'k6/data'
import { randomIntBetween, randomItem } from './random.js'

const API = `${__ENV.BASE_URL || 'http://localhost:8080'}/api/v1`
const VUS = Number(__ENV.VUS || 500)
const tokens = new SharedArray('tokens', () => JSON.parse(open('./tokens.json')))

export const options = {
    stages: [
        { duration: __ENV.RAMP || '30s', target: VUS },
        { duration: __ENV.DURATION || '2m', target: VUS },
        { duration: '10s', target: 0 },
    ],
    thresholds: {
        http_req_failed: ['rate<0.01'],
        'http_req_duration{kind:read}': ['p(99)<500'],
        checks: ['rate>0.99'],
    },
    summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
}

function headers() {
    return { Authorization: `Bearer ${tokens[__VU % tokens.length]}`, 'Content-Type': 'application/json' }
}

function read(name, path) {
    const response = http.get(API + path, { headers: headers(), tags: { kind: 'read', name } })
    check(response, { [`${name} answers`]: (r) => r.status === 200 })
    return response.status === 200 ? response.json() : undefined
}

function dashboard() {
    read('stats', '/batches/stats')
    read('runs', '/runs?size=5')
}

function reconciliation() {
    const run = randomItem(read('runs', '/runs?size=20')?.content ?? [])
    if (!run) return
    read('run', `/runs/${run.id}`)
    read('matches', `/runs/${run.id}/matches?size=20`)
}

function openItems() {
    read('breaks', '/breaks?status=OPEN&size=20')
}

function upload() {
    const file = 'source_type,date,amount,currency,reference\n' + [...Array(20).keys()]
        .map((i) => `${i % 2 ? 'BANK' : 'ERP'},2026-03-01,${Math.floor(i / 2) + 1}.00,EUR,${__VU}-${__ITER}-${1000 + Math.floor(i / 2)}`).join('\n')
    const params = { headers: headers(), tags: { kind: 'write', name: 'upload' } }
    const ticket = http.post(`${API}/batches/initiate`, JSON.stringify({ filename: 'load.csv', sizeBytes: file.length }), params)
    if (!check(ticket, { 'upload starts': (r) => r.status === 200 })) return
    http.put(ticket.json('presignedUrl'), file, { tags: { kind: 'write', name: 'storage' } })
    const done = http.post(`${API}/batches/${ticket.json('batchId')}/confirm`, null, params)
    check(done, { 'upload is accepted': (r) => r.status === 202 })
}

export default function () {
    const dice = Math.random()
    if (dice < 0.35) dashboard()
    else if (dice < 0.7) reconciliation()
    else if (dice < 0.995) openItems()
    else upload()
    sleep(randomIntBetween(1, 5))
}
