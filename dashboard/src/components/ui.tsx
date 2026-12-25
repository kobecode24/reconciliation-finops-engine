import { useEffect, useId, useRef, type ButtonHTMLAttributes, type ReactNode } from 'react'
import { AlertCircle, ChevronLeft, ChevronRight, Loader2, X } from 'lucide-react'
import { errorMessage } from '@/api/client'
import { buttonClass, type VARIANTS } from '@/lib/styles'
import { cn } from '@/lib/utils'
import { usePageTitle } from '@/hooks/usePageTitle'

export function PageHeader({ title, subtitle, children }: { title: string; subtitle?: ReactNode; children?: ReactNode }) {
    usePageTitle(title)
    return (
        <div className="flex flex-wrap items-start justify-between gap-4">
            <div>
                <h2 className="text-2xl font-bold tracking-tight text-foreground">{title}</h2>
                {subtitle && <div className="mt-1 text-sm text-muted-foreground">{subtitle}</div>}
            </div>
            {children && <div className="flex flex-wrap items-center gap-2">{children}</div>}
        </div>
    )
}

export function Card({ title, actions, className, children }: {
    title?: string; actions?: ReactNode; className?: string; children: ReactNode
}) {
    return (
        <section className={cn('rounded-xl border border-border bg-card p-5', className)}>
            {(title || actions) && (
                <div className="mb-4 flex items-center justify-between gap-3">
                    {title ? <h3 className="text-sm font-semibold text-foreground">{title}</h3> : <span />}
                    {actions}
                </div>
            )}
            {children}
        </section>
    )
}

export function Button({ variant, busy, className, children, disabled, ...props }: ButtonHTMLAttributes<HTMLButtonElement> & {
    variant?: keyof typeof VARIANTS; busy?: boolean
}) {
    return (
        <button type="button" className={cn(buttonClass(variant), className)} disabled={disabled || busy} {...props}>
            {busy && <Loader2 className="h-4 w-4 animate-spin" aria-hidden />}
            {children}
        </button>
    )
}

const TONES = {
    neutral: 'bg-muted text-muted-foreground',
    good: 'bg-success/15 text-emerald-700 dark:text-success',
    warn: 'bg-warning/15 text-amber-700 dark:text-warning',
    bad: 'bg-destructive/15 text-red-700 dark:text-red-400',
    info: 'bg-primary/15 text-blue-700 dark:text-blue-400',
} as const

const STATUS: Record<string, [keyof typeof TONES, string]> = {
    PENDING: ['neutral', 'Waiting'], PROCESSING: ['warn', 'Importing'], NEEDS_REVIEW: ['warn', 'Check rows'], IMPORTED: ['good', 'Imported'], FAILED: ['bad', 'Failed'],
    MATCHING: ['warn', 'Matching'], AWAITING_REVIEW: ['info', 'Needs review'], COMPLETED: ['good', 'Completed'],
    UNMATCHED: ['neutral', 'Open'], PROPOSED: ['info', 'Proposed'], MATCHED: ['good', 'Matched'], DISCREPANCY: ['warn', 'Accepted difference'],
    CONFIRMED: ['good', 'Confirmed'], REJECTED: ['bad', 'Rejected'], UNMATCH_PROPOSED: ['warn', 'Unmatch proposed'],
    OPEN: ['warn', 'Open'], CLOSED: ['neutral', 'Settled'], SIGNED_OFF: ['good', 'Signed off'],
}

export function Badge({ tone = 'neutral', children }: { tone?: keyof typeof TONES; children: ReactNode }) {
    return <span className={cn('inline-flex whitespace-nowrap rounded-full px-2.5 py-0.5 text-xs font-semibold', TONES[tone])}>{children}</span>
}

export function StatusBadge({ status }: { status: string }) {
    const [tone, label] = STATUS[status] ?? ['neutral', status]
    return <Badge tone={tone}>{label}</Badge>
}

export function ErrorNote({ error }: { error: unknown }) {
    if (!error) return null
    return (
        <div role="alert" className="flex items-start gap-2 rounded-lg border border-destructive/40 bg-destructive/10 p-3 text-sm text-foreground">
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-destructive" aria-hidden />
            <span>{typeof error === 'string' ? error : errorMessage(error)}</span>
        </div>
    )
}

export function Loading() {
    return (
        <div role="status" aria-label="Loading" className="flex justify-center py-12">
            <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
        </div>
    )
}

export interface Column<T> {
    header: string
    cell: (row: T) => ReactNode
    right?: boolean
}

interface Pages {
    page: { number: number; totalPages: number; totalElements: number }
}

/** A table with loading, error, empty state and paging. */
export function DataTable<T extends { id: string }>({ columns, query, empty, onPage, selected, onSelect, selectable }: {
    columns: Column<T>[]
    query: { data?: { content: T[] } & Pages; isPending: boolean; error: unknown }
    empty: string
    onPage?: (page: number) => void
    selected?: Set<string>
    onSelect?: (row: T) => void
    selectable?: (row: T) => boolean
}) {
    if (query.error && !query.data) return <ErrorNote error={query.error} />
    if (query.isPending || !query.data) return <Loading />
    const { content, page } = query.data
    if (content.length === 0) return <p className="py-10 text-center text-sm text-muted-foreground">{empty}</p>
    return (
        <>
            <div className="overflow-x-auto">
                <table className="w-full text-sm">
                    <thead>
                        <tr className="border-b border-border text-left text-xs text-muted-foreground">
                            {onSelect && <th className="w-8 py-2"><span className="sr-only">Select</span></th>}
                            {columns.map((column) => (
                                <th key={column.header} className={cn('px-2 py-2 font-medium', column.right && 'text-right')}>{column.header}</th>
                            ))}
                        </tr>
                    </thead>
                    <tbody>
                        {content.map((row) => (
                            <tr key={row.id} className="border-b border-border/60 last:border-0 hover:bg-accent/40">
                                {onSelect && (
                                    <td className="py-2">
                                        <input type="checkbox" aria-label="Select row" className="h-4 w-4 accent-primary"
                                            checked={selected?.has(row.id) ?? false} disabled={selectable && !selectable(row)}
                                            onChange={() => onSelect(row)} />
                                    </td>
                                )}
                                {columns.map((column) => (
                                    <td key={column.header} className={cn('px-2 py-2 text-foreground', column.right && 'text-right tabular-nums')}>
                                        {column.cell(row)}
                                    </td>
                                ))}
                            </tr>
                        ))}
                    </tbody>
                </table>
            </div>
            {onPage && page.totalPages > 1 && (
                <nav aria-label="Pages" className="mt-3 flex items-center justify-end gap-3 text-xs text-muted-foreground">
                    <span>{page.totalElements.toLocaleString('en')} entries, page {page.number + 1} of {page.totalPages}</span>
                    <Button aria-label="Previous page" className="p-1.5" disabled={page.number === 0} onClick={() => onPage(page.number - 1)}>
                        <ChevronLeft className="h-4 w-4" />
                    </Button>
                    <Button aria-label="Next page" className="p-1.5" disabled={page.number + 1 >= page.totalPages} onClick={() => onPage(page.number + 1)}>
                        <ChevronRight className="h-4 w-4" />
                    </Button>
                </nav>
            )}
        </>
    )
}

/** A label with its control. The control gets the id from the function. */
export function Field({ label, hint, className, children }: {
    label: string; hint?: string; className?: string; children: (id: string) => ReactNode
}) {
    const id = useId()
    return (
        <div className={className}>
            <label htmlFor={id} className="mb-1 block text-xs font-medium text-muted-foreground">{label}</label>
            {children(id)}
            {hint && <p className="mt-1 text-xs text-muted-foreground">{hint}</p>}
        </div>
    )
}

/** The dialog element of the browser: it keeps the focus inside and closes with Escape. */
export function Dialog({ title, onClose, children, wide }: { title: string; onClose: () => void; children: ReactNode; wide?: boolean }) {
    const ref = useRef<HTMLDialogElement>(null)
    const titleId = useId()
    useEffect(() => {
        const dialog = ref.current!
        if (!dialog.open) dialog.showModal()
    }, [])
    return (
        <dialog ref={ref} aria-labelledby={titleId} onCancel={(event) => { event.preventDefault(); onClose() }}
            className={cn('m-auto w-[calc(100%-2rem)] rounded-xl border border-border bg-card p-6 text-foreground shadow-2xl backdrop:bg-black/60',
                wide ? 'max-w-3xl' : 'max-w-lg')}>
            <div className="mb-4 flex items-start justify-between gap-4">
                <h3 id={titleId} className="text-lg font-semibold">{title}</h3>
                <button type="button" onClick={onClose} aria-label="Close" className="rounded p-1 text-muted-foreground hover:bg-accent">
                    <X className="h-4 w-4" />
                </button>
            </div>
            {children}
        </dialog>
    )
}
