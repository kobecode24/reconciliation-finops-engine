import type { AxiosResponse } from 'axios'
import api from './api'

/**
 * CSV Export Service for the FinOps Dashboard.
 *
 * Architecture Decision (Sprint 1):
 * ─────────────────────────────────
 * Current backend uses JWT Bearer tokens (no signed-URL mechanism).
 * Since iframes cannot attach Authorization headers, we use fetch+blob
 * for Sprint 1 exports (CSV files are typically KB-to-low-MB range).
 *
 * ⚠️ FUTURE: When backend adds signed-URL export endpoints, migrate
 * to the persistent <iframe> pattern documented in the implementation plan
 * to support 500MB+ exports without OOM risk.
 *
 * Safety Measures:
 * - URL.revokeObjectURL() called after download to prevent memory leak
 * - Single-export-at-a-time: callers must disable buttons during export
 * - Content-Disposition: attachment verified on backend (ExportController.java)
 */

/** Track active export to enforce single-export-at-a-time */
let isExporting = false

/**
 * Export batch transactions as CSV.
 *
 * @param batchId - UUID of the batch to export
 * @returns Promise that resolves when download is triggered
 * @throws Error if an export is already in progress
 */
export async function exportBatchCsv(batchId: string): Promise<void> {
    if (isExporting) {
        throw new Error('An export is already in progress. Please wait.')
    }

    isExporting = true
    try {
        const response = await api.get(`/batches/${batchId}/export/csv`, {
            responseType: 'blob',
        })

        triggerBlobDownload(
            response.data,
            extractFilename(response) ?? `batch_${batchId}.csv`
        )
    } finally {
        isExporting = false
    }
}

/**
 * Export pending AI reviews as CSV.
 *
 * @returns Promise that resolves when download is triggered
 * @throws Error if an export is already in progress
 */
export async function exportReviewsCsv(): Promise<void> {
    if (isExporting) {
        throw new Error('An export is already in progress. Please wait.')
    }

    isExporting = true
    try {
        const response = await api.get('/review/export/csv', {
            responseType: 'blob',
        })

        triggerBlobDownload(
            response.data,
            extractFilename(response) ?? 'pending_reviews.csv'
        )
    } finally {
        isExporting = false
    }
}

/**
 * Check if an export is currently in progress.
 * Used by UI components to disable export buttons.
 */
export function isExportInProgress(): boolean {
    return isExporting
}

// ── Private Helpers ──────────────────────────────────────────────

/**
 * Trigger a browser download from a Blob using a temporary <a> element.
 * Mandatory: URL.revokeObjectURL() is called to prevent memory leak.
 */
function triggerBlobDownload(blob: Blob, filename: string): void {
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = filename
    anchor.style.display = 'none'

    document.body.appendChild(anchor)
    anchor.click()
    document.body.removeChild(anchor)

    // CRITICAL: Revoke object URL to free memory (Claim A from plan)
    URL.revokeObjectURL(url)
}

/**
 * Extract filename from Content-Disposition header.
 * Falls back to null if header is missing or malformed.
 */
function extractFilename(response: Pick<AxiosResponse, 'headers'>): string | null {
    const disposition: unknown = response.headers['content-disposition']
    if (typeof disposition !== 'string') return null

    const match = disposition.match(/filename="?([^";\n]+)"?/)
    return match?.[1] ?? null
}
