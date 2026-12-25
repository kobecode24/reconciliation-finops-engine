import { CircleAlert, Files, House, ListChecks, Network, ScrollText, History, Scale, SlidersHorizontal, type LucideIcon } from 'lucide-react'
import { AUDITORS, MEMBERS, ROLES, type Role } from '@/lib/constants'

export interface Entry {
    label: string
    href: string
    icon: LucideIcon
    roles: Role[]
    count?: 'pendingReviews' | 'openItems'
}

/** The first four are on the bar of a phone, the others behind "Menu" */
export const ENTRIES: Entry[] = [
    { label: 'Dashboard', href: '/', icon: House, roles: MEMBERS },
    { label: 'Reconciliations', href: '/runs', icon: Scale, roles: MEMBERS },
    { label: 'Review', href: '/review', icon: ListChecks, roles: MEMBERS, count: 'pendingReviews' },
    { label: 'Open items', href: '/breaks', icon: CircleAlert, roles: MEMBERS, count: 'openItems' },
    { label: 'Files', href: '/files', icon: Files, roles: MEMBERS },
    { label: 'Matching rules', href: '/rules', icon: SlidersHorizontal, roles: MEMBERS },
    { label: 'History', href: '/history', icon: History, roles: AUDITORS },
    { label: 'Audit log', href: '/audit', icon: ScrollText, roles: AUDITORS },
    { label: 'System', href: '/system', icon: Network, roles: [...MEMBERS, ROLES.OPERATOR] },
]

export const entriesFor = (roles: string[]) => ENTRIES.filter((entry) => entry.roles.some((role) => roles.includes(role)))
