import { useState, useRef, useEffect } from 'react'
import { useStore, type Notification } from '@/store/useStore'
import { Bell, X, CheckCheck, Trash2, AlertTriangle, CheckCircle2, Info, AlertCircle } from 'lucide-react'
import { Link } from 'react-router-dom'
import { cn } from '@/lib/utils'

/**
 * NotificationBell — Dropdown notification center (P0.3).
 *
 * Features:
 * - Bell icon with unread badge
 * - Dropdown panel with recent notifications (bounded to 50)
 * - Mark all as read / Clear all actions
 * - Color-coded severity indicators
 * - Click-outside-to-close behavior
 */
export function NotificationBell() {
    const [isOpen, setIsOpen] = useState(false)
    const dropdownRef = useRef<HTMLDivElement>(null)

    const { notifications, unreadCount, markAllRead, clearNotifications } = useStore()

    // Click outside to close
    useEffect(() => {
        function handleClickOutside(event: MouseEvent) {
            if (dropdownRef.current && !dropdownRef.current.contains(event.target as Node)) {
                setIsOpen(false)
            }
        }
        if (isOpen) {
            document.addEventListener('mousedown', handleClickOutside)
        }
        return () => document.removeEventListener('mousedown', handleClickOutside)
    }, [isOpen])

    const handleToggle = () => {
        setIsOpen((prev) => !prev)
    }

    const handleMarkAllRead = () => {
        markAllRead()
    }

    return (
        <div className="relative" ref={dropdownRef}>
            {/* Bell Button */}
            <button
                id="notification-bell"
                aria-label="Notifications"
                onClick={handleToggle}
                className="relative inline-flex h-9 w-9 items-center justify-center rounded-lg border border-border bg-card text-foreground transition-colors hover:bg-accent"
            >
                <Bell className="h-4 w-4" />
                {unreadCount > 0 && (
                    <span className="absolute -right-1 -top-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-destructive px-1 text-[10px] font-bold text-destructive-foreground animate-in zoom-in-50">
                        {unreadCount > 99 ? '99+' : unreadCount}
                    </span>
                )}
            </button>

            {/* Dropdown Panel */}
            {isOpen && (
                <div className="absolute right-0 top-full z-50 mt-2 w-96 overflow-hidden rounded-xl border border-border bg-card shadow-2xl animate-in fade-in-0 slide-in-from-top-2">
                    {/* Header */}
                    <div className="flex items-center justify-between border-b border-border px-4 py-3">
                        <h3 className="text-sm font-semibold text-foreground">
                            Notifications
                        </h3>
                        <div className="flex items-center gap-1">
                            {notifications.length > 0 && (
                                <>
                                    <button
                                        onClick={handleMarkAllRead}
                                        className="rounded-md p-1.5 text-muted-foreground transition-colors hover:bg-accent hover:text-foreground"
                                        title="Mark all as read"
                                    >
                                        <CheckCheck className="h-3.5 w-3.5" />
                                    </button>
                                    <button
                                        onClick={() => clearNotifications()}
                                        className="rounded-md p-1.5 text-muted-foreground transition-colors hover:bg-accent hover:text-foreground"
                                        title="Clear all"
                                    >
                                        <Trash2 className="h-3.5 w-3.5" />
                                    </button>
                                </>
                            )}
                            <button
                                onClick={() => setIsOpen(false)}
                                className="rounded-md p-1.5 text-muted-foreground transition-colors hover:bg-accent hover:text-foreground"
                            >
                                <X className="h-3.5 w-3.5" />
                            </button>
                        </div>
                    </div>

                    {/* Notification List */}
                    <div className="max-h-96 overflow-y-auto">
                        {notifications.length === 0 ? (
                            <div className="flex flex-col items-center justify-center py-10 text-center">
                                <Bell className="h-8 w-8 text-muted-foreground/30" />
                                <p className="mt-2 text-sm text-muted-foreground">
                                    No notifications yet
                                </p>
                                <p className="mt-0.5 text-xs text-muted-foreground/70">
                                    Real-time updates will appear here
                                </p>
                            </div>
                        ) : (
                            <div className="divide-y divide-border">
                                {notifications.map((notif) => (
                                    <Link key={notif.id} to={notif.path ?? '/'} onClick={() => setIsOpen(false)} className="block">
                                        <NotificationItem notification={notif} />
                                    </Link>
                                ))}
                            </div>
                        )}
                    </div>

                    {/* Footer */}
                    {notifications.length > 0 && (
                        <div className="border-t border-border px-4 py-2">
                            <p className="text-center text-xs text-muted-foreground">
                                {notifications.length} notification{notifications.length !== 1 ? 's' : ''}
                                {unreadCount > 0 && ` · ${unreadCount} unread`}
                            </p>
                        </div>
                    )}
                </div>
            )}
        </div>
    )
}

// ── Sub-Component ───────────────────────────────────────────────

function NotificationItem({ notification }: { notification: Notification }) {
    const severityConfig = {
        info: { icon: Info, color: 'text-blue-400', bg: 'bg-blue-500/10' },
        success: { icon: CheckCircle2, color: 'text-emerald-400', bg: 'bg-emerald-500/10' },
        warning: { icon: AlertTriangle, color: 'text-amber-400', bg: 'bg-amber-500/10' },
        error: { icon: AlertCircle, color: 'text-red-400', bg: 'bg-red-500/10' },
    }

    const config = severityConfig[notification.severity] ?? severityConfig.info
    const Icon = config.icon

    const timeAgo = formatTimeAgo(notification.timestamp)

    return (
        <div
            className={cn(
                'flex gap-3 px-4 py-3 transition-colors hover:bg-accent/50',
                !notification.read && 'bg-primary/5'
            )}
        >
            <div className={cn('mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-lg', config.bg)}>
                <Icon className={cn('h-3.5 w-3.5', config.color)} />
            </div>
            <div className="min-w-0 flex-1">
                <div className="flex items-start justify-between gap-2">
                    <p className={cn(
                        'text-sm',
                        notification.read ? 'text-muted-foreground' : 'font-medium text-foreground'
                    )}>
                        {notification.title}
                    </p>
                    {!notification.read && (
                        <div className="mt-1.5 h-2 w-2 shrink-0 rounded-full bg-primary" />
                    )}
                </div>
                <p className="mt-0.5 text-xs text-muted-foreground line-clamp-2">
                    {notification.message}
                </p>
                <p className="mt-1 text-[10px] text-muted-foreground/60">
                    {timeAgo}
                </p>
            </div>
        </div>
    )
}

// ── Utility ─────────────────────────────────────────────────────

function formatTimeAgo(timestamp: string): string {
    try {
        const now = Date.now()
        const then = new Date(timestamp).getTime()
        const diffMs = now - then

        if (diffMs < 60_000) return 'Just now'
        if (diffMs < 3_600_000) return `${Math.floor(diffMs / 60_000)}m ago`
        if (diffMs < 86_400_000) return `${Math.floor(diffMs / 3_600_000)}h ago`
        return `${Math.floor(diffMs / 86_400_000)}d ago`
    } catch {
        return ''
    }
}
