import { Component, type ErrorInfo, type ReactNode } from 'react'
import { Loading } from '@/components/ui'
import { isMissingFile, isReloading } from '@/lib/newVersion'
import { buttonClass } from '@/lib/styles'

interface ErrorBoundaryProps {
    children: ReactNode
    /** When this key changes, the error state resets (pass location.key for route changes). */
    resetKey?: string
    onReset?: () => void
}

interface ErrorBoundaryState {
    hasError: boolean
    error: Error | null
}

/**
 * Route-aware Error Boundary (P2.10).
 *
 * Catches synchronous render errors and displays a fallback UI.
 * Automatically resets when `resetKey` (typically `location.key`) changes,
 * so navigating to a different route clears the error state.
 *
 * Limitations (by React design):
 * - Does NOT catch errors in event handlers (use try/catch)
 * - Does NOT catch errors in async code (use .catch())
 * - Does NOT catch errors in SSR (we're SPA-only)
 */
export class ErrorBoundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
    constructor(props: ErrorBoundaryProps) {
        super(props)
        this.state = { hasError: false, error: null }
    }

    static getDerivedStateFromError(error: Error): ErrorBoundaryState {
        return { hasError: true, error }
    }

    componentDidCatch(error: Error, errorInfo: ErrorInfo): void {
        console.error('[ErrorBoundary] Caught error:', error, errorInfo)
    }

    componentDidUpdate(prevProps: ErrorBoundaryProps): void {
        // Reset error state when the route changes (location.key changes)
        if (
            this.state.hasError &&
            prevProps.resetKey !== this.props.resetKey
        ) {
            this.setState({ hasError: false, error: null })
        }
    }

    handleRetry = (): void => {
        this.setState({ hasError: false, error: null })
        this.props.onReset?.()
    }

    render(): ReactNode {
        if (this.state.hasError && isMissingFile(this.state.error)) {
            return isReloading() ? <Loading /> : (
                <div role="alert" className="max-w-[65ch] space-y-4 py-6">
                    <h1 className="text-[1.625rem] leading-tight font-bold">This page could not be loaded</h1>
                    <p>Maybe there is a new version, or the connection is gone. Your data is not affected.</p>
                    {/* React remembers that the file is missing, so only loading everything again helps */}
                    <div className="flex gap-2">
                        <button type="button" onClick={() => window.location.reload()} className={buttonClass('primary')}>Load again</button>
                        <a href="/" className={buttonClass()}>Dashboard</a>
                    </div>
                </div>
            )
        }
        if (this.state.hasError) {
            return (
                <div role="alert" className="max-w-[65ch] space-y-4 py-6">
                    <h1 className="text-[1.625rem] leading-tight font-bold">Something went wrong</h1>
                    <p>This page has a mistake and cannot be shown. Your data is not affected. Try again, or go to another page.</p>
                    {this.state.error && (
                        <pre className="overflow-auto rounded-lg bg-muted p-3 text-sm whitespace-pre-wrap">{this.state.error.message}</pre>
                    )}
                    <div className="flex gap-2">
                        <button type="button" onClick={this.handleRetry} className={buttonClass('primary')}>Try Again</button>
                        <a href="/" className={buttonClass()}>Dashboard</a>
                    </div>
                </div>
            )
        }

        return this.props.children
    }
}
