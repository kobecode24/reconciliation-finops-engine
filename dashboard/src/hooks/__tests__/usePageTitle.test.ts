/**
 * usePageTitle Hook Tests
 *
 * Verifies:
 * - Sets document.title with app name suffix
 * - Restores previous title on unmount
 * - Updates title when pageTitle prop changes
 */
import { describe, it, expect, beforeEach } from 'vitest'
import { renderHook } from '@testing-library/react'
import { usePageTitle } from '../usePageTitle'

describe('usePageTitle', () => {
    const ORIGINAL_TITLE = 'Original Title'

    beforeEach(() => {
        document.title = ORIGINAL_TITLE
    })

    it('sets document.title with app name suffix', () => {
        renderHook(() => usePageTitle('Dashboard'))

        expect(document.title).toBe('Dashboard — FinOps Reconciliation')
    })

    it('restores previous title on unmount', () => {
        const { unmount } = renderHook(() => usePageTitle('Dashboard'))

        expect(document.title).toBe('Dashboard — FinOps Reconciliation')

        unmount()

        expect(document.title).toBe(ORIGINAL_TITLE)
    })

    it('updates title when pageTitle prop changes', () => {
        const { rerender } = renderHook(
            ({ title }: { title: string }) => usePageTitle(title),
            { initialProps: { title: 'Dashboard' } }
        )

        expect(document.title).toBe('Dashboard — FinOps Reconciliation')

        rerender({ title: 'Audit Log' })

        expect(document.title).toBe('Audit Log — FinOps Reconciliation')
    })
})
