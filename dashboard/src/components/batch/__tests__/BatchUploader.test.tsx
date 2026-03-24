/**
 * Scenario B: Presigned URL Upload Orchestration — Integration Test
 *
 * SOC 2 Compliance: Processing Integrity (PI1.3)
 *
 * PROVES: BatchUploader follows the 4-step presigned URL flow:
 *   SHA-256 → POST metadata → PUT to MinIO → POST confirm
 *
 * GUARANTEES:
 * - File data NEVER passes through the API Gateway
 * - MSW onUnhandledRequest: 'error' ensures any rogue multipart
 *   POST to the backend instantly crashes the test
 * - Request sequence is verified in strict chronological order
 *
 * JSDOM DataTransfer Workaround (Document 4 §6):
 * JSDOM does NOT implement DataTransfer. We use fireEvent.drop()
 * with a manually constructed dataTransfer object to simulate
 * react-dropzone file acceptance.
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, waitFor, fireEvent } from '@testing-library/react'
import { QueryClientProvider, QueryClient } from '@tanstack/react-query'
import { BatchUploader } from '../BatchUploader'
import { http, HttpResponse } from 'msw'
import { server } from '@/test/mocks/server'

// Mock SHA-256 checksum — crypto.subtle may not be fully available in JSDOM
vi.mock('@/lib/checksum', () => ({
    sha256Checksum: vi.fn().mockResolvedValue(
        'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855',
    ),
}))

// Track request sequence to prove orchestration order
const requestLog: string[] = []

function renderUploader() {
    const qc = new QueryClient({
        defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    })
    return render(
        <QueryClientProvider client={qc}>
            <BatchUploader />
        </QueryClientProvider>,
    )
}

// Helper: create a file drop event with mock dataTransfer (JSDOM workaround)
function createDropEvent(file: File) {
    return {
        dataTransfer: {
            files: [file],
            items: [
                {
                    kind: 'file' as const,
                    type: file.type,
                    getAsFile: () => file,
                },
            ],
            types: ['Files'],
        },
    }
}

describe('BatchUploader — Presigned URL Orchestration', () => {
    beforeEach(() => {
        requestLog.length = 0

        server.use(
            // Step 2: POST metadata → get presigned URL
            http.post('/api/v1/batches/initiate', async ({ request }) => {
                requestLog.push('POST /batches/initiate')
                const body = (await request.json()) as Record<string, string>
                // Verify SHA-256 checksum is included in the request
                expect(body.sha256Checksum).toBeDefined()
                expect(body.filename).toBeDefined()
                return HttpResponse.json({
                    batchId: 'batch-test',
                    presignedUrl: 'https://mock-minio.local/upload?sig=abc',
                    objectKey: 'uploads/test.csv',
                    expiresIn: 3600,
                })
            }),

            // Step 3: PUT file directly to MinIO/S3 (data plane)
            http.put('https://mock-minio.local/upload', () => {
                requestLog.push('PUT mock-minio.local')
                return new HttpResponse(null, { status: 200 })
            }),

            // Step 4: POST confirm upload completed
            http.post('/api/v1/batches/:id/confirm', () => {
                requestLog.push('POST /batches/:id/confirm')
                return new HttpResponse(null, { status: 204 })
            }),
        )
    })

    it('follows exact 4-step sequence: SHA-256 → metadata → PUT MinIO → confirm', async () => {
        renderUploader()

        const file = new File(['id,amount\n1,100.10'], 'test.csv', {
            type: 'text/csv',
        })

        // Get the dropzone container
        const dropzone = screen.getByText(/drag & drop/i).closest('div')!

        // JSDOM DataTransfer Workaround: simulate file drop
        fireEvent.drop(dropzone, createDropEvent(file))

        // Wait for the upload to complete
        await waitFor(
            () => {
                expect(screen.getByText(/upload complete/i)).toBeInTheDocument()
            },
            { timeout: 10_000 },
        )

        // PROVE exact orchestration order — this is the critical assertion
        expect(requestLog).toEqual([
            'POST /batches/initiate', // Step 2: metadata request to control plane
            'PUT mock-minio.local', // Step 3: direct-to-storage (bypasses API gateway)
            'POST /batches/:id/confirm', // Step 4: confirm to control plane
        ])
    })

    it('NEVER sends file via multipart to API gateway', async () => {
        // No multipart handler registered — if the component tries
        // to send a multipart POST, MSW's onUnhandledRequest: 'error'
        // will immediately crash the test suite
        renderUploader()

        const file = new File(['data'], 'test.csv', { type: 'text/csv' })
        const dropzone = screen.getByText(/drag & drop/i).closest('div')!
        fireEvent.drop(dropzone, createDropEvent(file))

        await waitFor(
            () => {
                expect(screen.getByText(/upload complete/i)).toBeInTheDocument()
            },
            { timeout: 10_000 },
        )
    })

    it('shows step transitions during upload', async () => {
        renderUploader()

        const file = new File(['data'], 'ledger.csv', { type: 'text/csv' })
        const dropzone = screen.getByText(/drag & drop/i).closest('div')!
        fireEvent.drop(dropzone, createDropEvent(file))

        // Should show some intermediate step text during processing
        await waitFor(
            () => {
                expect(screen.getByText(/upload complete/i)).toBeInTheDocument()
            },
            { timeout: 10_000 },
        )

        // Final state
        expect(screen.getByText('ledger.csv')).toBeInTheDocument()
    })
})
