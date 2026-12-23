import { useAuth } from '@/hooks/useAuth'
import { useQueryClient } from '@tanstack/react-query'
import { useNotifications } from '@/hooks/useWebSocket'
import { useStore } from '@/store/useStore'
import { ThemeToggle } from './ThemeToggle'
import { NotificationBell } from './NotificationBell'
import { LogOut, Menu, Wifi, WifiOff } from 'lucide-react'

export function Header() {
    const { displayName, tenant, signoutRedirect } = useAuth()
    const queryClient = useQueryClient()
    const addNotification = useStore((state) => state.addNotification)
    const toggleSidebar = useStore((state) => state.toggleSidebar)
    const isConnected = useNotifications((message) => {
        addNotification(message)
        void queryClient.invalidateQueries() // something changed on the server
    })

    return (
        <header className="sticky top-0 z-30 flex h-16 items-center justify-between border-b border-border bg-background/80 px-6 backdrop-blur-md">
            {/* Left — Page title area */}
            <div className="flex items-center gap-3">
                <button onClick={toggleSidebar} aria-label="Menu" className="rounded-lg p-2 text-muted-foreground hover:bg-accent md:hidden">
                    <Menu className="h-5 w-5" />
                </button>
                <h1 className="text-lg font-semibold text-foreground">FinOps Reconciliation</h1>
                {tenant && <span className="rounded-full bg-muted px-2.5 py-0.5 text-xs text-muted-foreground">{tenant}</span>}
            </div>

            {/* Right — Controls */}
            <div className="flex items-center gap-3">
                {/* WebSocket status */}
                <div
                    className="flex items-center gap-1.5 text-xs"
                    title={isConnected ? 'Real-time connected' : 'Reconnecting...'}
                >
                    {isConnected ? (
                        <Wifi className="h-3.5 w-3.5 text-success" />
                    ) : (
                        <WifiOff className="h-3.5 w-3.5 text-muted-foreground animate-pulse" />
                    )}
                    <span className={isConnected ? 'text-success' : 'text-muted-foreground'}>
                        {isConnected ? 'Live' : 'Offline'}
                    </span>
                </div>

                {/* Notifications — P0.3 */}
                <NotificationBell />

                <ThemeToggle />

                {/* User */}
                <div className="flex items-center gap-2 rounded-lg border border-border bg-card px-3 py-1.5">
                    <div className="flex h-7 w-7 items-center justify-center rounded-full bg-primary text-xs font-bold text-primary-foreground">
                        {displayName.charAt(0).toUpperCase()}
                    </div>
                    <span className="text-sm font-medium text-foreground">
                        {displayName}
                    </span>
                </div>

                {/* Logout */}
                <button
                    onClick={() => signoutRedirect()}
                    className="inline-flex h-9 w-9 items-center justify-center rounded-lg border border-border bg-card text-muted-foreground transition-colors hover:bg-destructive hover:text-destructive-foreground"
                    title="Sign out"
                    aria-label="Sign out"
                >
                    <LogOut className="h-4 w-4" />
                </button>
            </div>
        </header>
    )
}
