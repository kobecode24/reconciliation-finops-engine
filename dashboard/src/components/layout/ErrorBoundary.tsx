import { Component, type ErrorInfo, type ReactNode } from 'react'
import { AlertTriangle, RefreshCw, Home } from 'lucide-react'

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
        if (this.state.hasError) {
            return (
                <div className="flex h-[70vh] flex-col items-center justify-center gap-6 px-6 text-center">
                    <div className="flex h-16 w-16 items-center justify-center rounded-2xl bg-destructive/10">
                        <AlertTriangle className="h-8 w-8 text-destructive" />
                    </div>

                    <div>
                        <h2 className="text-xl font-semibold text-foreground">
                            Something went wrong
                        </h2>
                        <p className="mt-2 max-w-md text-sm text-muted-foreground">
                            An unexpected error occurred while rendering this page.
                            You can try again or navigate to a different page.
                        </p>
                    </div>

                    {/* Error details (dev-friendly) */}
                    {this.state.error && (
                        <pre className="max-w-lg overflow-auto rounded-lg border border-border bg-muted/50 p-4 text-left text-xs text-muted-foreground">
                            {this.state.error.message}
                        </pre>
                    )}

                    <div className="flex items-center gap-3">
                        <button
                            onClick={this.handleRetry}
                            className="inline-flex items-center gap-2 rounded-lg bg-primary px-5 py-2.5 text-sm font-medium text-primary-foreground shadow-sm transition-all hover:bg-primary/90 active:scale-[0.98]"
                        >
                            <RefreshCw className="h-4 w-4" />
                            Try Again
                        </button>
                        <a
                            href="/"
                            className="inline-flex items-center gap-2 rounded-lg border border-border px-5 py-2.5 text-sm font-medium text-foreground transition-all hover:bg-accent"
                        >
                            <Home className="h-4 w-4" />
                            Dashboard
                        </a>
                    </div>
                </div>
            )
        }

        return this.props.children
    }
}
