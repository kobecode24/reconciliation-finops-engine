import { useEffect, useId, useRef, type ButtonHTMLAttributes, type ReactNode } from 'react'
import { AlertCircle, ChevronLeft, ChevronRight, Loader2, X } from 'lucide-react'
import { errorMessage } from '@/api/client'
import { buttonClass, type VARIANTS } from '@/lib/styles'
import { cn } from '@/lib/utils'
import { usePageTitle } from '@/hooks/usePageTitle'

export function PageHeader({ title, period, subtitle, children }: { title: string; period?: string; subtitle?: ReactNode; children?: ReactNode }) {
    usePageTitle(period ? `${title}, ${period}` : title)
    return (
        <div className="flex flex-wrap items-start justify-between gap-x-6 gap-y-4">
            <div className="min-w-0 max-w-[75ch]">
                <h1 className="text-[1.625rem] leading-tight font-bold break-words">{title}</h1>
                {period && <p className="text-lg leading-snug">{period}</p>}
                {subtitle && <div className="mt-1.5 text-muted-foreground">{subtitle}</div>}
            </div>
            {children && <div className="flex flex-wrap items-center gap-2">{children}</div>}
        </div>
    )
}

/** A part of a page. With `sheet` its content lies on a white sheet that goes to the edge, for lists. */
export function Card({ title, note, actions, className, sheet, children }: {
    title?: string; note?: ReactNode; actions?: ReactNode; className?: string; sheet?: boolean; children: ReactNode
}) {
    const id = useId()
    return (
        <section aria-labelledby={title && id} className={className}>
            {(title || actions) && (
                <div className="mb-2.5 flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
                    {title && (
                        <div className="flex flex-wrap items-baseline gap-x-3">
                            <h2 id={id} className="text-[17px] font-semibold">{title}</h2>
                            {note && <span className="text-muted-foreground">{note}</span>}
                        </div>
                    )}
                    {actions}
                </div>
            )}
            <div className={cn('rounded-xl bg-card shadow-[0_0_0_1px_var(--border)] max-md:-mx-4 max-md:rounded-none', sheet ? 'overflow-clip' : 'p-4 md:p-5')}>{children}</div>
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

/** Colour is kept for what needs a person. What is done stays quiet. */
const TONES = {
    neutral: 'bg-muted text-muted-foreground',
    good: 'bg-muted text-foreground',
    warn: 'bg-todo-soft text-todo',
    bad: 'bg-bad-soft text-bad',
} as const

const STATUS: Record<string, [keyof typeof TONES, string]> = {
    PENDING: ['neutral', 'Waiting'], PROCESSING: ['neutral', 'Importing'], NEEDS_REVIEW: ['warn', 'Check rows'], IMPORTED: ['good', 'Imported'], FAILED: ['bad', 'Failed'],
    MATCHING: ['neutral', 'Matching'], AWAITING_REVIEW: ['warn', 'Needs review'], COMPLETED: ['good', 'Completed'],
    UNMATCHED: ['neutral', 'Open'], PROPOSED: ['warn', 'Proposed'], MATCHED: ['good', 'Matched'], DISCREPANCY: ['good', 'Accepted difference'],
    CONFIRMED: ['good', 'Confirmed'], REJECTED: ['neutral', 'Rejected'], UNMATCH_PROPOSED: ['warn', 'Unmatch proposed'],
    OPEN: ['warn', 'Open'], CLOSED: ['good', 'Settled'], SIGNED_OFF: ['good', 'Signed off'],
}

export function Badge({ tone = 'neutral', children }: { tone?: keyof typeof TONES; children: ReactNode }) {
    return <span className={cn('inline-flex rounded-md px-2 py-0.5 text-[13px] leading-snug font-semibold whitespace-nowrap', TONES[tone])}>{children}</span>
}

export function StatusBadge({ status }: { status: string }) {
    const [tone, label] = STATUS[status] ?? ['neutral', status]
    return <Badge tone={tone}>{label}</Badge>
}

/** @param retry offers another try, for what was asked and not for what the user has entered */
export function ErrorNote({ error, retry }: { error: unknown; retry?: () => unknown }) {
    if (!error) return null
    return (
        <div role="alert" className="flex flex-wrap items-center gap-x-3 gap-y-2 rounded-lg bg-bad-soft px-4 py-3">
            <AlertCircle className="h-5 w-5 shrink-0 text-bad" aria-hidden />
            <span className="min-w-0 flex-1 basis-48 break-words">{typeof error === 'string' ? error : errorMessage(error)}</span>
            {retry && <Button onClick={() => void retry()}>Try again</Button>}
        </div>
    )
}

/** Grey rows where the content will be, so that nothing jumps when it comes */
export function Loading({ rows = 5 }: { rows?: number }) {
    return (
        <div role="status" aria-label="Loading" className="divide-y divide-border motion-safe:animate-pulse">
            {Array.from({ length: rows }, (_, index) => (
                <div key={index} className="flex items-center justify-between gap-8 px-4 py-4 md:px-5">
                    <span className="h-3 rounded-sm bg-muted" style={{ width: `${45 - (index * 7) % 20}%` }} />
                    <span className="h-3 w-20 rounded-sm bg-muted" />
                </div>
            ))}
        </div>
    )
}

export function Empty({ title, children }: { title: string; children?: ReactNode }) {
    return (
        <div className="px-4 py-10 text-center md:px-5">
            <p className="font-semibold">{title}</p>
            {children && <div className="mx-auto mt-1 max-w-[60ch] text-muted-foreground">{children}</div>}
        </div>
    )
}

export interface Column<T> {
    header: string
    cell: (row: T) => ReactNode
    right?: boolean
    /** On a phone a row is no table line: the lead and the amount come first, the others below. `label` names a value that says nothing alone */
    phone?: 'lead' | 'amount' | 'label' | 'hide'
}

export interface Pages {
    page: { number: number; totalPages: number; totalElements: number }
}

export interface ListQuery<T> {
    data?: { content: T[] } & Pages
    isPending: boolean
    error: unknown
    refetch?: () => unknown
}

export function Paging({ page, onPage }: Pages & { onPage: (page: number) => void }) {
    if (page.totalPages <= 1) return null
    return (
        <nav aria-label="Pages" className="flex items-center justify-end gap-2 border-t border-border px-4 py-2.5 text-muted-foreground md:px-5">
            <span className="mr-auto">{page.totalElements.toLocaleString('en')} entries, page {page.number + 1} of {page.totalPages}</span>
            <Button aria-label="Previous page" className="px-2.5" disabled={page.number === 0} onClick={() => onPage(page.number - 1)}>
                <ChevronLeft className="h-5 w-5" aria-hidden />
            </Button>
            <Button aria-label="Next page" className="px-2.5" disabled={page.number + 1 >= page.totalPages} onClick={() => onPage(page.number + 1)}>
                <ChevronRight className="h-5 w-5" aria-hidden />
            </Button>
        </nav>
    )
}

/** Dense rows with loading, error, empty state and paging. Lives in a Card with `sheet`. */
export function DataTable<T extends { id: string }>({ label, columns, query, empty, onPage }: {
    label: string
    columns: Column<T>[]
    query: ListQuery<T>
    empty: ReactNode
    onPage?: (page: number) => void
}) {
    if (query.error && !query.data) return <div className="p-4"><ErrorNote error={query.error} retry={query.refetch} /></div>
    if (query.isPending || !query.data) return <Loading />
    const { content, page } = query.data
    if (content.length === 0) return typeof empty === 'string' ? <Empty title={empty} /> : empty
    return (
        <>
            {/* The roles are repeated, because browsers forget them when CSS turns a table into blocks */}
            <table role="table" aria-label={label} className="rows w-full border-collapse">
                <thead role="rowgroup">
                    <tr role="row" className="border-b border-border text-left text-[13px] text-muted-foreground">
                        {columns.map((column) => (
                            <th key={column.header} role="columnheader" scope="col" className={cn('px-2.5 py-2 font-medium first:pl-5 last:pr-5', column.right && 'text-right')}>{column.header}</th>
                        ))}
                    </tr>
                </thead>
                <tbody role="rowgroup">
                    {content.map((row) => (
                        <tr key={row.id} role="row" className="border-b border-border last:border-0 hover:bg-muted/50">
                            {columns.map((column) => (
                                <td key={column.header} role="cell" data-label={column.phone === 'label' ? column.header : undefined}
                                    className={cn('px-2.5 py-1.5 [overflow-wrap:anywhere] first:pl-5 last:pr-5', column.right && 'text-right',
                                        column.phone === 'lead' && 'lead', column.phone === 'amount' && 'amount', column.phone === 'hide' && 'not-on-phone')}>
                                    {column.cell(row)}
                                </td>
                            ))}
                        </tr>
                    ))}
                </tbody>
            </table>
            {onPage && <Paging page={page} onPage={onPage} />}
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
            <label htmlFor={id} className="mb-1 block font-medium">{label}</label>
            {children(id)}
            {hint && <p className="mt-1 text-sm text-muted-foreground">{hint}</p>}
        </div>
    )
}

/** The dialog element of the browser: it keeps the focus inside and closes with Escape. */
export function Dialog({ title, onClose, children, wide }: { title: string; onClose: () => void; children: ReactNode; wide?: boolean }) {
    const ref = useRef<HTMLDialogElement>(null)
    const titleId = useId()
    useEffect(() => {
        const dialog = ref.current!
        const before = document.activeElement
        if (!dialog.open) dialog.showModal()
        // It is taken away and not closed, so the browser does not give the focus back
        return () => { if (before instanceof HTMLElement && before.isConnected) before.focus() }
    }, [])
    return (
        <dialog ref={ref} aria-labelledby={titleId} onCancel={(event) => { event.preventDefault(); onClose() }}
            className={cn('m-auto max-h-[calc(100dvh-2rem)] w-[calc(100%-1.5rem)] overflow-y-auto rounded-xl bg-card p-5 text-foreground shadow-[0_12px_40px_rgb(0_0_0/0.3)] backdrop:bg-black/55 md:p-6',
                wide ? 'max-w-3xl' : 'max-w-lg')}>
            <div className="mb-4 flex items-start justify-between gap-4">
                <h2 id={titleId} className="min-w-0 pt-1 text-xl leading-tight font-bold break-words">{title}</h2>
                <Button variant="quiet" onClick={onClose} aria-label="Close" className="-mt-1 -mr-2 px-2.5"><X className="h-5 w-5" aria-hidden /></Button>
            </div>
            {children}
        </dialog>
    )
}
