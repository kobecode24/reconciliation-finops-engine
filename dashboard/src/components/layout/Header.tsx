import { useAuth } from '@/hooks/useAuth'
import { useRealtimeUpdates } from '@/hooks/useWebSocket'
import { ThemeToggle } from './ThemeToggle'
import { useStore } from '@/store/useStore'
import { Bell, LogOut, Wifi, WifiOff } from 'lucide-react'

export function Header() {
    const { displayName, signoutRedirect } = useAuth()
    const { isConnected } = useRealtimeUpdates()
    const { unreadCount } = useStore()

    return (
        <header className="sticky top-0 z-30 flex h-16 items-center justify-between border-b border-border bg-background/80 px-6 backdrop-blur-md">
            {/* Left — Page title area */}
            <div className="flex items-center gap-3">
                <h1 className="text-lg font-semibold text-foreground">
                    FinOps Reconciliation Engine
                </h1>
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

                {/* Notifications */}
                <button className="relative inline-flex h-9 w-9 items-center justify-center rounded-lg border border-border bg-card text-foreground transition-colors hover:bg-accent">
                    <Bell className="h-4 w-4" />
                    {unreadCount > 0 && (
                        <span className="absolute -right-1 -top-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-destructive px-1 text-[10px] font-bold text-destructive-foreground">
                            {unreadCount > 99 ? '99+' : unreadCount}
                        </span>
                    )}
                </button>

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
                >
                    <LogOut className="h-4 w-4" />
                </button>
            </div>
        </header>
    )
}
