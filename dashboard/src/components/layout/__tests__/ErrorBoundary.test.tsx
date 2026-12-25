/**
 * ErrorBoundary Component Tests — Tier 1 #4 (UX Crash Prevention)
 *
 * Verifies:
 * - Renders children when no error occurs
 * - Displays error fallback UI when a child throws
 * - Shows the error message in the fallback
 * - "Try Again" button resets error state and calls onReset
 * - Error resets when resetKey changes (route navigation)
 * - Contains a "Dashboard" link for escape route
 */
import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { ErrorBoundary } from '../ErrorBoundary'
import { reloadWhenFilesAreGone } from '@/lib/newVersion'

// A component that throws on demand
function ThrowError({ shouldThrow }: { shouldThrow: boolean }) {
    if (shouldThrow) {
        throw new Error('Test explosion')
    }
    return <div>Content renders fine</div>
}

// Suppress console.error for expected errors in tests
const consoleSpy = vi.spyOn(console, 'error').mockImplementation(() => {})

describe('ErrorBoundary', () => {
    afterEach(() => {
        consoleSpy.mockClear()
    })

    it('renders children when no error occurs', () => {
        render(
            <ErrorBoundary>
                <div>Hello FinOps</div>
            </ErrorBoundary>
        )

        expect(screen.getByText('Hello FinOps')).toBeInTheDocument()
    })

    it('displays error fallback UI when a child component throws', () => {
        render(
            <ErrorBoundary>
                <ThrowError shouldThrow={true} />
            </ErrorBoundary>
        )

        expect(screen.getByText('Something went wrong')).toBeInTheDocument()
        expect(screen.queryByText('Content renders fine')).not.toBeInTheDocument()
    })

    it('shows the error message in the fallback', () => {
        render(
            <ErrorBoundary>
                <ThrowError shouldThrow={true} />
            </ErrorBoundary>
        )

        expect(screen.getByText('Test explosion')).toBeInTheDocument()
    })

    it('"Try Again" button calls onReset callback', () => {
        const onReset = vi.fn()

        render(
            <ErrorBoundary onReset={onReset}>
                <ThrowError shouldThrow={true} />
            </ErrorBoundary>
        )

        expect(screen.getByText('Something went wrong')).toBeInTheDocument()

        // Click "Try Again" — resets boundary, child re-throws, boundary catches again
        // But onReset callback must have been called
        fireEvent.click(screen.getByText('Try Again'))

        expect(onReset).toHaveBeenCalledTimes(1)
    })

    it('resets error state when resetKey changes (route navigation)', () => {
        const { rerender } = render(
            <ErrorBoundary resetKey="page-1">
                <ThrowError shouldThrow={true} />
            </ErrorBoundary>
        )

        expect(screen.getByText('Something went wrong')).toBeInTheDocument()

        // Simulate route change by updating resetKey with non-throwing component
        rerender(
            <ErrorBoundary resetKey="page-2">
                <ThrowError shouldThrow={false} />
            </ErrorBoundary>
        )

        expect(screen.getByText('Content renders fine')).toBeInTheDocument()
    })

    it('contains a Dashboard escape route link', () => {
        render(
            <ErrorBoundary>
                <ThrowError shouldThrow={true} />
            </ErrorBoundary>
        )

        const dashboardLink = screen.getByText('Dashboard')
        expect(dashboardLink).toBeInTheDocument()
        expect(dashboardLink.closest('a')).toHaveAttribute('href', '/')
    })

    it('says what it is if the file of a page is gone, and never calls it a mistake', () => {
        sessionStorage.clear()
        const target = new EventTarget()
        const gone = new TypeError('Failed to fetch dynamically imported module')
        const fails = () => target.dispatchEvent(Object.assign(new Event('vite:preloadError'), { payload: gone }))
        const Gone = () => { throw gone }

        reloadWhenFilesAreGone(target, () => {})
        fails()
        const { unmount } = render(<ErrorBoundary><Gone /></ErrorBoundary>)
        expect(screen.getByRole('status', { name: 'Loading' })).toBeInTheDocument()
        expect(screen.queryByRole('alert')).toBeNull()
        unmount()

        reloadWhenFilesAreGone(target, () => {}) // after everything was loaded again, and it did not help
        fails()
        render(<ErrorBoundary><Gone /></ErrorBoundary>)
        expect(screen.getByRole('alert')).toHaveTextContent('This page could not be loaded')
        expect(screen.getByRole('alert')).not.toHaveTextContent(/mistake|fetch/)
        expect(screen.getByRole('button', { name: 'Load again' })).toBeInTheDocument()
    })
})
