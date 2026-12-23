/**
 * Export Service Tests — Tier 1 #3 (Data Integrity + Memory Safety)
 *
 * Approach: Mock the axios `api` module to bypass the JSDOM limitation
 * where `responseType: 'blob'` hangs with MSW. The export service's
 * primary value is in the browser download orchestration:
 * - URL.createObjectURL → anchor click → revokeObjectURL
 * - Concurrent export guard
 * - Content-Disposition filename extraction
 *
 * The HTTP layer (axios + MSW) is separately verified by batchService tests.
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

// Mock the api module BEFORE importing exportService
vi.mock('../api', () => ({
    default: {
        get: vi.fn(),
    },
}))

import api from '../api'
import {
    exportBatchCsv,
    exportReviewsCsv,
    isExportInProgress,
} from '../exportService'

const mockedApi = { get: vi.mocked(api.get) }

// Track anchor element creation
const mockClick = vi.fn()
let capturedAnchor: { href: string; download: string }

beforeEach(() => {
    vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:mock-url')
    vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => {})

    capturedAnchor = { href: '', download: '' }
    const realCreateElement = document.createElement.bind(document)
    vi.spyOn(document, 'createElement').mockImplementation((tag: string) => {
        if (tag === 'a') {
            const anchor = {
                href: '',
                download: '',
                style: { display: '' },
                click: mockClick,
            }
            // Capture for assertions
            capturedAnchor = anchor
            return anchor as unknown as HTMLAnchorElement
        }
        return realCreateElement(tag)
    })
    vi.spyOn(document.body, 'appendChild').mockImplementation((node) => node)
    vi.spyOn(document.body, 'removeChild').mockImplementation((node) => node)
})

afterEach(() => {
    vi.restoreAllMocks()
    mockClick.mockClear()
    mockedApi.get.mockReset()
})

/** Helper to create a successful CSV blob response */
function csvResponse(filename: string) {
    return {
        data: new Blob(['csv-data'], { type: 'text/csv' }),
        headers: {
            'content-disposition': `attachment; filename="${filename}"`,
        },
    }
}

describe('exportService', () => {
    describe('exportBatchCsv', () => {
        it('triggers blob download and revokes object URL to prevent memory leak', async () => {
            mockedApi.get.mockResolvedValueOnce(csvResponse('batch_001.csv'))

            await exportBatchCsv('batch-001')

            // Correct endpoint called with blob responseType
            expect(mockedApi.get).toHaveBeenCalledWith(
                '/batches/batch-001/export/csv',
                { responseType: 'blob' }
            )
            // createObjectURL → click → revokeObjectURL lifecycle
            expect(URL.createObjectURL).toHaveBeenCalledTimes(1)
            expect(mockClick).toHaveBeenCalledTimes(1)
            // CRITICAL: revokeObjectURL must be called to free memory
            expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:mock-url')
        })

        it('resets isExportInProgress flag after network failure', async () => {
            mockedApi.get.mockRejectedValueOnce(new Error('Network Error'))

            await expect(exportBatchCsv('batch-001')).rejects.toThrow('Network Error')
            // Flag must be reset in the finally block
            expect(isExportInProgress()).toBe(false)
        })

        it('extracts filename from Content-Disposition header', async () => {
            mockedApi.get.mockResolvedValueOnce(csvResponse('custom_export.csv'))

            await exportBatchCsv('batch-001')

            expect(capturedAnchor.download).toBe('custom_export.csv')
        })

        it('falls back to default filename when Content-Disposition is absent', async () => {
            mockedApi.get.mockResolvedValueOnce({
                data: new Blob(['data']),
                headers: {}, // no content-disposition
            })

            await exportBatchCsv('batch-001')

            expect(capturedAnchor.download).toBe('batch_batch-001.csv')
        })
    })

    describe('exportReviewsCsv', () => {
        it('downloads reviews CSV from the correct endpoint', async () => {
            mockedApi.get.mockResolvedValueOnce(csvResponse('pending_reviews.csv'))

            await exportReviewsCsv()

            expect(mockedApi.get).toHaveBeenCalledWith(
                '/review/export/csv',
                { responseType: 'blob' }
            )
            expect(URL.createObjectURL).toHaveBeenCalledTimes(1)
            expect(mockClick).toHaveBeenCalledTimes(1)
            expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:mock-url')
        })
    })

    describe('isExportInProgress', () => {
        it('returns false when no export is active', () => {
            expect(isExportInProgress()).toBe(false)
        })
    })

    // Concurrent guard test MUST be last — it leaves isExporting=true permanently
    // because the first promise never resolves (module-level state)
    describe('concurrent export guard', () => {
        it('throws when a concurrent export is already in progress', async () => {
            mockedApi.get.mockReturnValueOnce(new Promise(() => {})) // never resolves

            const _first = exportBatchCsv('batch-001')

            await expect(exportBatchCsv('batch-002')).rejects.toThrow(
                'An export is already in progress'
            )
        })
    })
})
