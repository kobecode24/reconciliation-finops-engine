import { useQuery } from '@tanstack/react-query'
import { NavLink } from 'react-router-dom'
import { getStats } from '@/api/finops'
import { useAuth } from '@/hooks/useAuth'
import { MEMBERS } from '@/lib/constants'
import { cn } from '@/lib/utils'
import { entriesFor, type Entry } from './entries'

/** How many wait for a person. Read after the name of the link, so that the name stays the same. */
function useCount() {
    const { roles } = useAuth()
    const stats = useQuery({ queryKey: ['stats'], queryFn: getStats, refetchInterval: 15_000, enabled: MEMBERS.some((role) => roles.includes(role)) })
    return (entry: Entry) => (entry.count ? stats.data?.[entry.count] : undefined) || undefined
}

const shown = (count: number) => (count > 999 ? '999+' : count)

/** In the bar at the top of a wide window */
export function TopNavigation() {
    const { roles } = useAuth()
    const count = useCount()
    return (
        <nav aria-label="Main" className="hidden min-w-0 flex-1 gap-0.5 menu:flex">
            {entriesFor(roles).map((entry) => (
                <NavLink key={entry.href} to={entry.href} end={entry.href === '/'} aria-label={entry.label} aria-description={count(entry) ? `${count(entry)} waiting` : undefined}
                    className={({ isActive }) => cn('flex items-center gap-1.5 rounded-lg px-2.5 py-2 whitespace-nowrap transition-colors duration-150 hover:bg-shell-active', isActive && 'bg-shell-active font-semibold')}>
                    {entry.label}
                    {count(entry) && <span aria-hidden data-count={shown(count(entry)!)} className="after:content-[attr(data-count)] rounded-full bg-[oklch(0.86_0.1_80)] px-1.5 text-[13px] leading-5 font-semibold text-[oklch(0.27_0.05_60)]" />}
                </NavLink>
            ))}
        </nav>
    )
}

/** At the bottom of a phone, where the thumb is. The other pages are in the menu at the top */
export function BottomNavigation() {
    const { roles } = useAuth()
    const count = useCount()
    const entries = entriesFor(roles).slice(0, 4)
    if (entries.length < 2) return null
    return (
        <nav aria-label="Main" className="grid shrink-0 grid-cols-4 bg-shell pb-[env(safe-area-inset-bottom)] text-shell-ink md:hidden">
            {entries.map((entry) => (
                <NavLink key={entry.href} to={entry.href} end={entry.href === '/'} aria-label={entry.label} aria-description={count(entry) ? `${count(entry)} waiting` : undefined}
                    className={({ isActive }) => cn('relative flex flex-col items-center gap-0.5 px-0.5 pt-2 pb-2.5 text-xs leading-tight', isActive && 'bg-shell-active font-semibold')}>
                    <entry.icon className="h-5 w-5" aria-hidden />
                    {entry.label}
                    {count(entry) && <span aria-hidden data-count={shown(count(entry)!)} className="after:content-[attr(data-count)] absolute top-1 left-1/2 ml-2 rounded-full bg-[oklch(0.86_0.1_80)] px-1.5 text-xs leading-4 font-semibold text-[oklch(0.27_0.05_60)]" />}
                </NavLink>
            ))}
        </nav>
    )
}
