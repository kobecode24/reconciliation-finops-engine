import { Suspense } from 'react'
import { Outlet, useLocation } from 'react-router-dom'
import { Loading } from '@/components/ui'
import { ErrorBoundary } from './ErrorBoundary'
import { Header } from './Header'
import { BottomNavigation } from './Navigation'
import { ResetNote } from './ResetNote'

export function AppLayout() {
    const location = useLocation()
    return (
        <div className="flex h-dvh flex-col">
            <a href="#content" className="sr-only z-50 rounded-lg bg-card px-4 py-2 font-semibold focus:not-sr-only focus:absolute focus:top-2 focus:left-2">Skip to the content</a>
            <Header />
            <ResetNote className="border-b border-border bg-muted px-4 py-1.5 text-sm md:px-6" />
            <main id="content" tabIndex={0} className="min-w-0 flex-1 overflow-x-clip overflow-y-auto -outline-offset-2">
                <div className="mx-auto max-w-[82.5rem] px-4 py-6 md:px-8 md:py-8">
                    <ErrorBoundary resetKey={location.key}>
                        <Suspense fallback={<Loading />}><Outlet /></Suspense>
                    </ErrorBoundary>
                </div>
            </main>
            <BottomNavigation />
        </div>
    )
}
