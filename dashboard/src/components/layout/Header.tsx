import { useQueryClient } from '@tanstack/react-query'
import { LogOut, Menu, Moon, Sun } from 'lucide-react'
import { Link, NavLink } from 'react-router-dom'
import { useAuth } from '@/hooks/useAuth'
import { useNotifications } from '@/hooks/useWebSocket'
import { cn } from '@/lib/utils'
import { useStore } from '@/store/useStore'
import { entriesFor } from './entries'
import { TopNavigation } from './Navigation'
import { NotificationBell } from './NotificationBell'
import { Popover } from './Popover'
import { SourceNote } from './SourceNote'

/** Two points and a line between them: the sign for a match everywhere in this application */
export function Mark({ className }: { className?: string }) {
    return (
        <svg viewBox="0 0 30 10" className={cn('w-[30px] shrink-0', className)} aria-hidden>
            <path d="M5 5h20" stroke="currentColor" strokeWidth="2.2" /><circle cx="5" cy="5" r="4.4" fill="currentColor" /><circle cx="25" cy="5" r="4.4" fill="currentColor" />
        </svg>
    )
}

const itemClass = 'flex min-h-11 w-full items-center gap-3 rounded-lg px-3 text-left hover:bg-muted'

export function Header() {
    const { displayName, tenant, roles, signoutRedirect } = useAuth()
    const { theme, toggleTheme } = useStore()
    const queryClient = useQueryClient()
    const addNotification = useStore((state) => state.addNotification)
    const isConnected = useNotifications((message) => {
        addNotification(message)
        void queryClient.invalidateQueries() // something changed on the server
    })
    const account = (
        <div className="border-t border-border p-2">
            <button type="button" onClick={toggleTheme} className={itemClass}>
                {theme === 'dark' ? <Sun className="h-5 w-5" aria-hidden /> : <Moon className="h-5 w-5" aria-hidden />} {theme === 'dark' ? 'Light colours' : 'Dark colours'}
            </button>
            <button type="button" onClick={() => void signoutRedirect()} className={itemClass}><LogOut className="h-5 w-5" aria-hidden /> Sign out</button>
        </div>
    )
    const who = (
        <div className="px-5 py-3.5">
            <p className="font-semibold break-words">{displayName}</p>
            <p className="text-muted-foreground">{tenant ? `Organization ${tenant}` : 'All organizations'}</p>
            <SourceNote className="mt-2 text-sm text-muted-foreground" />
        </div>
    )
    return (
        <header className="z-30 flex h-15 shrink-0 items-center gap-3 bg-shell px-4 text-shell-ink md:px-6 menu:gap-5">
            <Link to="/" className="flex min-h-10 items-center gap-2.5 font-bold whitespace-nowrap"><Mark /> FinOps Reconciliation</Link>
            <TopNavigation />
            <div className="ml-auto flex items-center gap-1">
                {tenant && (
                    <span className="mr-1 flex items-center gap-1.5 text-sm" title={isConnected ? 'Changes appear by themselves' : 'Trying to connect again'}>
                        <span aria-hidden className={cn('h-2 w-2 rounded-full border-2 border-current', isConnected && 'bg-current')} />
                        <span className="max-[400px]:sr-only">{isConnected ? 'Live' : 'Offline'}</span>
                    </span>
                )}
                {tenant && <NotificationBell />}
                <span className="hidden menu:block">
                    <Popover label="Account" panelClass="md:w-72" buttonClass="px-2" icon={
                        <span aria-hidden className="flex h-7 w-7 items-center justify-center rounded-full bg-shell-ink text-sm font-bold text-shell">{displayName.charAt(0).toUpperCase()}</span>
                    }>{() => <>{who}{account}</>}</Popover>
                </span>
                <span className="menu:hidden">
                    <Popover label="Menu" panelClass="md:w-72" icon={<Menu className="h-6 w-6" aria-hidden />}>
                        {(close) => (
                            <>
                                {who}
                                <nav aria-label="All pages" className="border-t border-border p-2">
                                    {entriesFor(roles).map((entry) => (
                                        <NavLink key={entry.href} to={entry.href} end={entry.href === '/'} onClick={close}
                                            className={({ isActive }) => cn(itemClass, isActive && 'bg-muted font-semibold')}>
                                            <entry.icon className="h-5 w-5" aria-hidden /> {entry.label}
                                        </NavLink>
                                    ))}
                                </nav>
                                {account}
                            </>
                        )}
                    </Popover>
                </span>
            </div>
        </header>
    )
}
