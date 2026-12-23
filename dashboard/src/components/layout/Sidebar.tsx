import { NavLink } from 'react-router-dom'
import { useAuth } from '@/hooks/useAuth'
import { useStore } from '@/store/useStore'
import { AUDITORS, ROLES, type Role } from '@/lib/constants'
import { cn } from '@/lib/utils'
import {
    ChevronLeft, ChevronRight, Files, History, Inbox, Landmark, LayoutDashboard, Scale, ScrollText, ShieldCheck,
    SlidersHorizontal, type LucideIcon,
} from 'lucide-react'

const everyone = Object.values(ROLES)

const navItems: { label: string; href: string; icon: LucideIcon; roles: Role[] }[] = [
    { label: 'Dashboard', href: '/', icon: LayoutDashboard, roles: everyone },
    { label: 'Reconciliations', href: '/runs', icon: Scale, roles: everyone },
    { label: 'Review', href: '/review', icon: ShieldCheck, roles: everyone },
    { label: 'Open items', href: '/breaks', icon: Inbox, roles: everyone },
    { label: 'Files', href: '/files', icon: Files, roles: everyone },
    { label: 'Matching rules', href: '/rules', icon: SlidersHorizontal, roles: everyone },
    { label: 'History', href: '/history', icon: History, roles: AUDITORS },
    { label: 'Audit log', href: '/audit', icon: ScrollText, roles: AUDITORS },
]

export function Sidebar() {
    const { roles } = useAuth()
    const { sidebarOpen, toggleSidebar } = useStore()

    const visibleItems = navItems.filter((item) =>
        item.roles.some((r: Role) => roles.includes(r))
    )

    return (
        <>
            {/* Mobile backdrop (P2.13) — hidden on desktop via CSS */}
            <div
                className="sidebar-backdrop"
                data-visible={sidebarOpen}
                onClick={toggleSidebar}
            />
            <aside
                data-open={sidebarOpen}
                className={cn(
                    'fixed left-0 top-0 z-40 flex h-full flex-col border-r border-sidebar-border bg-sidebar transition-all duration-300',
                    sidebarOpen ? 'w-64' : 'w-16'
            )}
        >
            {/* Logo */}
            <div className="flex h-16 items-center gap-3 border-b border-sidebar-border px-4">
                <div className="flex h-9 w-9 items-center justify-center rounded-lg bg-primary text-primary-foreground">
                    <Landmark className="h-5 w-5" />
                </div>
                {sidebarOpen && (
                    <div className="flex flex-col">
                        <span className="text-sm font-semibold text-sidebar-foreground">
                            FinOps
                        </span>
                        <span className="text-xs text-muted-foreground">
                            Reconciliation
                        </span>
                    </div>
                )}
            </div>

            {/* Navigation */}
            <nav className="flex-1 space-y-1 px-2 py-4">
                {visibleItems.map((item) => (
                    <NavLink
                        key={item.href}
                        to={item.href}
                        aria-label={item.label}
                        onClick={() => window.innerWidth <= 768 && toggleSidebar()}
                        className={({ isActive }) =>
                            cn(
                                'flex items-center gap-3 rounded-lg px-3 py-2.5 text-sm font-medium transition-all duration-200',
                                isActive
                                    ? 'bg-primary/10 text-primary'
                                    : 'text-muted-foreground hover:bg-accent hover:text-accent-foreground',
                                !sidebarOpen && 'justify-center px-2'
                            )
                        }
                    >
                        <item.icon className="h-5 w-5 shrink-0" />
                        {sidebarOpen && <span>{item.label}</span>}
                    </NavLink>
                ))}
            </nav>

            {/* Collapse toggle */}
            <div className="border-t border-sidebar-border p-2">
                <button
                    onClick={toggleSidebar}
                    aria-label={sidebarOpen ? 'Collapse menu' : 'Expand menu'}
                    className="flex w-full items-center justify-center rounded-lg p-2 text-muted-foreground transition-colors hover:bg-accent hover:text-accent-foreground"
                >
                    {sidebarOpen ? (
                        <ChevronLeft className="h-4 w-4" />
                    ) : (
                        <ChevronRight className="h-4 w-4" />
                    )}
                </button>
            </div>
        </aside>
        </>
    )
}
