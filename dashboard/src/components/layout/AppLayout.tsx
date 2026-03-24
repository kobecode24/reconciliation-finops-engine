import { Outlet } from 'react-router-dom'
import { Sidebar } from './Sidebar'
import { Header } from './Header'
import { useStore } from '@/store/useStore'
import { cn } from '@/lib/utils'
import { useEffect } from 'react'

export function AppLayout() {
    const { sidebarOpen } = useStore()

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

                <main className="flex-1 overflow-y-auto p-6">
                    <Outlet />
                </main>
            </div>
        </div>
    )
}
