import { useEffect } from 'react'

const APP_NAME = 'FinOps Reconciliation'

/**
 * Sets the document title for the current page.
 * Automatically prepends the page title to the app name.
 *
 * Usage: usePageTitle('Dashboard') → "Dashboard — FinOps Reconciliation"
 */
export function usePageTitle(pageTitle: string) {
    useEffect(() => {
        const prev = document.title
        document.title = `${pageTitle} — ${APP_NAME}`
        return () => {
            document.title = prev
        }
    }, [pageTitle])
}
