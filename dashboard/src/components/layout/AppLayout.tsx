import { Outlet, useLocation } from 'react-router-dom'
import { Sidebar } from './Sidebar'
import { Header } from './Header'
import { ResetNote } from './ResetNote'
import { ErrorBoundary } from './ErrorBoundary'
import { useStore } from '@/store/useStore'
import { cn } from '@/lib/utils'
import { useEffect } from 'react'

export function AppLayout() {
    const { sidebarOpen } = useStore()
    const location = useLocation()

    useEffect(() => {
        document.body.setAttribute('data-hydration-state', 'complete')
        return () => document.body.removeAttribute('data-hydration-state')
    }, [])

    return (
        <div className="flex h-screen overflow-hidden bg-background">
            <Sidebar />

            <div
                className={cn(
                    'flex flex-1 flex-col transition-all duration-300',
                    sidebarOpen ? 'ml-64' : 'ml-16'
                )}
            >
                <Header />
                <ResetNote className="border-b border-border bg-muted px-6 py-2 text-sm text-muted-foreground" />

                <main className="flex-1 overflow-y-auto p-6">
                    <ErrorBoundary resetKey={location.key}>
                        <Outlet />
                    </ErrorBoundary>
                </main>
            </div>
        </div>
    )
}

