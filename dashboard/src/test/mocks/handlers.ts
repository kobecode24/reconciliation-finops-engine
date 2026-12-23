/**
 * MSW REST API Handlers
 *
 * Intercepts all HTTP requests at the network boundary.
 * Matches every endpoint used by batchService.ts, auditService.ts,
 * reviewService.ts, historyService.ts, and exportService.ts.
 *
 * CRITICAL: Monetary values are STRINGS — matching backend
 * Jackson @JsonFormat(shape = STRING) on BigDecimal fields.
 */
import { http, HttpResponse } from 'msw'
import {
    mockBatches,
    mockBatchStats,
    mockTransactions,
    mockReviewItems,
    mockHistoricalTransactions,
} from './data/factories'

/** Pagination metadata as the backend sends it */
const pageInfo = (totalElements: number) => ({ size: 20, number: 0, totalElements, totalPages: 1 })

export const restHandlers = [
    // ── Batch Endpoints ──

    // GET /api/v1/batches — list batches with optional status filter
    http.get('/api/v1/batches', ({ request }) => {
        const url = new URL(request.url)
        const status = url.searchParams.get('status')
        const filtered = status
            ? mockBatches.filter((b) => b.status === status)
            : mockBatches
        return HttpResponse.json({
            content: filtered,
            page: pageInfo(filtered.length),
        })
    }),

    // GET /api/v1/batches/stats — dashboard KPI stats
    http.get('/api/v1/batches/stats', () => HttpResponse.json(mockBatchStats)),

    // GET /api/v1/batches/:id — single batch details
    http.get('/api/v1/batches/:id', ({ params }) => {
        const batch = mockBatches.find((b) => b.id === params.id)
        if (!batch) return new HttpResponse(null, { status: 404 })
        return HttpResponse.json(batch)
    }),

    // POST /api/v1/batches/initiate — request presigned URL for upload
    http.post('/api/v1/batches/initiate', async ({ request }) => {
        const body = (await request.json()) as Record<string, unknown>
        return HttpResponse.json({
            batchId: 'test-batch-123',
            presignedUrl: 'https://mock-minio.local/bucket/file.csv?signature=abc',
            objectKey: `uploads/${body.fileName}`,
            expiresIn: 3600,
        })
    }),

    // POST /api/v1/batches/:id/confirm — confirm upload
    http.post('/api/v1/batches/:id/confirm', () =>
        new HttpResponse(null, { status: 204 }),
    ),

    // PUT to presigned URL (MinIO/S3 mock) — direct file upload
    http.put('https://mock-minio.local/*', () =>
        new HttpResponse(null, { status: 200 }),
    ),

    // GET /api/v1/batches/:id/transactions — reconciliation data
    http.get('/api/v1/batches/:id/transactions', () =>
        HttpResponse.json({
            content: mockTransactions,
            page: pageInfo(mockTransactions.length),
        }),
    ),

    // GET /api/v1/batches/:id/export/csv — export batch as CSV blob
    http.get('/api/v1/batches/:id/export/csv', ({ params }) =>
        new HttpResponse('id,ref,amount\ntx-001,INV-001,100.10\n', {
            status: 200,
            headers: {
                'Content-Type': 'text/csv',
                'Content-Disposition': `attachment; filename="batch_${params.id}.csv"`,
            },
        }),
    ),

    // ── Review Endpoints ──

    // GET /api/v1/review/pending — paginated pending reviews
    http.get('/api/v1/review/pending', () =>
        HttpResponse.json({
            content: mockReviewItems,
            page: pageInfo(mockReviewItems.length),
        }),
    ),

    // GET /api/v1/review/count — pending review count
    http.get('/api/v1/review/count', () => HttpResponse.json(2)),

    // POST /api/v1/review/:id/approve — approve AI suggestion
    http.post('/api/v1/review/:id/approve', async ({ params, request }) => {
        const body = (await request.json()) as Record<string, unknown>
        const item = mockReviewItems.find((r) => r.id === params.id)
        if (!item) return new HttpResponse(null, { status: 404 })
        return HttpResponse.json({
            ...item,
            matchStatus: 'APPROVED',
            approvedAt: '2026-03-15T12:00:00Z',
            approvedBy: 'analyst-user',
            reviewRationale: body.rationale,
        })
    }),

    // POST /api/v1/review/:id/reject — reject AI suggestion
    http.post('/api/v1/review/:id/reject', async ({ params, request }) => {
        const body = (await request.json()) as Record<string, unknown>
        const item = mockReviewItems.find((r) => r.id === params.id)
        if (!item) return new HttpResponse(null, { status: 404 })
        return HttpResponse.json({
            ...item,
            matchStatus: 'REJECTED',
            reviewRationale: body.rationale,
        })
    }),

    // POST /api/v1/review/bulk-approve — bulk approve above confidence threshold
    http.post('/api/v1/review/bulk-approve', () =>
        HttpResponse.json({ approvedCount: 1, eligibleCount: 2 }),
    ),

    // GET /api/v1/review/export/csv — export reviews as CSV blob
    http.get('/api/v1/review/export/csv', () =>
        new HttpResponse('id,ref,amount,status\nreview-001,INV-0050,1234.56,AI_SUGGESTED\n', {
            status: 200,
            headers: {
                'Content-Type': 'text/csv',
                'Content-Disposition': 'attachment; filename="pending_reviews.csv"',
            },
        }),
    ),

    // ── History Endpoints ──

    // GET /api/v1/history/:logicalTxId — full revision history
    http.get('/api/v1/history/:logicalTxId', () =>
        HttpResponse.json(mockHistoricalTransactions),
    ),

    // GET /api/v1/history/:logicalTxId/as-of — time-travel query
    http.get('/api/v1/history/:logicalTxId/as-of', () =>
        HttpResponse.json([mockHistoricalTransactions[0]]),
    ),

    // GET /api/v1/audit — audit log entries (matches AuditLog type)
    http.get('/api/v1/audit', () =>
        HttpResponse.json({
            content: [
                {
                    id: 'a-1',
                    action: 'CREATE',
                    entityType: 'BATCH',
                    entityId: 'b1a2c3d4-e5f6-7890-abcd-ef1234567890',
                    actor: 'john.doe',
                    previousState: null,
                    newState: { status: 'PENDING', fileName: 'invoices-2026-Q1.csv' },
                    ipAddress: '192.168.1.10',
                    traceId: 'abc123def456ghi789jkl012mno345pq',
                    createdAt: new Date(Date.now() - 300_000).toISOString(), // 5 min ago
                },
                {
                    id: 2,
                    action: 'MATCH',
                    entityType: 'TRANSACTION',
                    entityId: 'f9e8d7c6-b5a4-3210-fedc-ba0987654321',
                    actor: 'system',
                    previousState: { matchStatus: 'UNMATCHED' },
                    newState: { matchStatus: 'MATCHED', matchConfidence: '97.5' },
                    ipAddress: '10.0.0.1',
                    traceId: 'xyz789abc012def345ghi678jkl901mno',
                    createdAt: new Date(Date.now() - 60_000).toISOString(), // 1 min ago
                },
            ],
            page: pageInfo(2),
        }),
    ),
]

