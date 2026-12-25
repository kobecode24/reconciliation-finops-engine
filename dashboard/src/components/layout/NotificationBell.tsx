import { AlertCircle, AlertTriangle, Bell, CheckCircle2, Info, X } from 'lucide-react'
import { Link } from 'react-router-dom'
import { Button } from '@/components/ui'
import { cn } from '@/lib/utils'
import { useStore, type Notification } from '@/store/useStore'
import { Popover } from './Popover'

const SEVERITY = {
    info: { icon: Info, color: 'text-primary' },
    success: { icon: CheckCircle2, color: 'text-primary' },
    warning: { icon: AlertTriangle, color: 'text-todo' },
    error: { icon: AlertCircle, color: 'text-bad' },
}

/** What happened since the page was opened, the newest first */
export function NotificationBell() {
    const { notifications, unreadCount, markAllRead, clearNotifications } = useStore()
    return (
        <Popover id="notification-bell" label="Notifications" description={unreadCount > 0 ? `${unreadCount} unread` : undefined} icon={
            <>
                <Bell className="h-5 w-5" aria-hidden />
                {unreadCount > 0 && <span aria-hidden data-count={unreadCount > 99 ? '99+' : unreadCount} className="after:content-[attr(data-count)] absolute top-0.5 right-0.5 rounded-full bg-[oklch(0.86_0.1_80)] px-1 text-xs leading-4 font-bold text-[oklch(0.27_0.05_60)]" />}
            </>
        }>
            {(close) => (
                <>
                    <div className="flex items-center justify-between border-b border-border py-1.5 pr-2 pl-5">
                        <h2 className="font-semibold">Notifications</h2>
                        <Button variant="quiet" aria-label="Close" className="px-2.5" onClick={close}><X className="h-5 w-5" aria-hidden /></Button>
                    </div>
                    {notifications.length === 0 ? (
                        <div className="px-5 py-8 text-center">
                            <p className="font-semibold">No notifications yet</p>
                            <p className="text-muted-foreground">You see here when an import or a reconciliation has finished, as long as this page is open.</p>
                        </div>
                    ) : (
                        <>
                            <ul className="divide-y divide-border">
                                {notifications.map((item) => <li key={item.id}><Item item={item} onOpen={close} /></li>)}
                            </ul>
                            <div className="flex justify-end gap-1 border-t border-border p-1.5">
                                <Button variant="quiet" title="Mark all as read" onClick={markAllRead}>All read</Button>
                                <Button variant="quiet" title="Clear all" onClick={clearNotifications}>Clear</Button>
                            </div>
                        </>
                    )}
                </>
            )}
        </Popover>
    )
}

function Item({ item, onOpen }: { item: Notification; onOpen: () => void }) {
    const { icon: Icon, color } = SEVERITY[item.severity] ?? SEVERITY.info
    return (
        <Link to={item.path ?? '/'} onClick={onOpen} className={cn('flex gap-3 px-5 py-3 hover:bg-muted', !item.read && 'bg-muted/60')}>
            <Icon className={cn('mt-0.5 h-5 w-5 shrink-0', color)} aria-hidden />
            <span className="min-w-0 flex-1">
                <span className={cn('block', !item.read && 'font-semibold')}>{item.title}</span>
                <span className="block break-words text-muted-foreground">{item.message}</span>
                <span className="block text-sm text-muted-foreground">{!item.read && 'New, '}{timeAgo(item.timestamp)}</span>
            </span>
        </Link>
    )
}

function timeAgo(timestamp: string): string {
    const minutes = Math.floor((Date.now() - new Date(timestamp).getTime()) / 60_000)
    if (minutes < 1) return 'just now'
    if (minutes < 60) return `${minutes} min ago`
    if (minutes < 1_440) return `${Math.floor(minutes / 60)} h ago`
    return `${Math.floor(minutes / 1_440)} days ago`
}
