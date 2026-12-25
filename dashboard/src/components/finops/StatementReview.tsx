import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ChevronLeft, ChevronRight, Plus, Trash2 } from 'lucide-react'
import { confirmDraft, discardDraft, getDraft, getDraftPage } from '@/api/finops'
import type { Batch, StatementDraft } from '@/api/types'
import { Button, Card, Dialog, ErrorNote, Field, Loading } from '@/components/ui'
import { addMoney, isAmount, subtractMoney } from '@/lib/currency'
import { inputClass } from '@/lib/styles'
import { cn } from '@/lib/utils'

interface Row {
    key: number
    date: string
    text: string
    amount: string
    doubt: string | null
    page: number
}

/** The page of the statement next to what was read from it, for a person to correct. */
export function StatementReview({ batch, canEdit }: { batch: Batch; canEdit: boolean }) {
    const query = useQuery({ queryKey: ['draft', batch.id], queryFn: () => getDraft(batch.id), staleTime: Infinity })
    if (query.error && !query.data) return <ErrorNote error={query.error} retry={query.refetch} />
    if (!query.data) return <Loading />
    return <Editor batch={batch} draft={query.data} canEdit={canEdit} />
}

function Editor({ batch, draft, canEdit }: { batch: Batch; draft: StatementDraft; canEdit: boolean }) {
    const queryClient = useQueryClient()
    const [opening, setOpening] = useState(draft.openingBalance ?? '')
    const [closing, setClosing] = useState(draft.closingBalance ?? '')
    const [page, setPage] = useState(() => draft.rows.find((row) => row.doubt)?.page ?? 1)
    const [rows, setRows] = useState<Row[]>(() => draft.rows.map((row, key) => ({
        ...row, key, date: row.date ?? '', amount: row.amount ?? '',
    })))

    const change = (key: number, value: Partial<Row>) =>
        setRows((current) => current.map((row) => (row.key === key ? { ...row, ...value } : row)))
    const addRow = () => setRows((current) => [...current, {
        key: Math.max(-1, ...current.map((row) => row.key)) + 1, date: current.at(-1)?.date ?? '', text: '', amount: '', doubt: null, page,
    }])

    const complete = rows.length > 0 && isAmount(opening) && isAmount(closing) && rows.every((row) => row.date && isAmount(row.amount))
    const difference = complete ? subtractMoney(closing, rows.reduce((sum, row) => addMoney(sum, row.amount), opening), 2) : undefined
    const balanced = difference !== undefined && /^-?0\.00$/.test(difference)

    const done = () => queryClient.invalidateQueries({ queryKey: ['batch', batch.id] })
    const confirm = useMutation({
        mutationFn: () => confirmDraft(batch.id, {
            openingBalance: opening, closingBalance: closing, rows: rows.map(({ date, text, amount }) => ({ date, text, amount })),
        }),
        onSuccess: done,
    })
    const discard = useMutation({ mutationFn: () => discardDraft(batch.id), onSuccess: done })
    const [discarding, setDiscarding] = useState(false)
    const doubtful = rows.filter((row) => row.doubt).length

    return (
        <div className="grid items-start gap-6 xl:grid-cols-2 *:min-w-0">
            <PageView batchId={batch.id} page={page} pages={draft.pages} onPage={setPage} />
            <Card title={`${rows.length} rows, ${doubtful} to check`} actions={canEdit && (
                <Button onClick={addRow}><Plus className="h-4 w-4" aria-hidden /> Row</Button>
            )}>
                <p className="mb-4 text-muted-foreground">
                    {draft.scanned ? 'The text of this scan was recognized.' : 'This PDF was read automatically.'} Compare the marked rows with the page.
                    {draft.doubts.map((doubt) => <span key={doubt} className="block text-todo">{doubt}.</span>)}
                </p>
                <div className="mb-4 grid grid-cols-2 gap-3">
                    <Field label="Opening balance">{(id) => <input id={id} className={inputClass} value={opening} disabled={!canEdit} onChange={(event) => setOpening(event.target.value)} />}</Field>
                    <Field label="Closing balance">{(id) => <input id={id} className={inputClass} value={closing} disabled={!canEdit} onChange={(event) => setClosing(event.target.value)} />}</Field>
                </div>
                <ol className="max-h-[60vh] space-y-2 overflow-y-auto pr-1" tabIndex={0} aria-label="Rows of the statement">
                    {rows.map((row, index) => (
                        <li key={row.key} className={cn('rounded-lg border border-border p-2', row.doubt && 'border-todo bg-todo-soft')} onFocus={() => setPage(row.page)}>
                            <div className="flex gap-2 max-md:flex-wrap">
                                <input type="date" aria-label={`Date of row ${index + 1}`} className={cn(inputClass, 'w-38 px-2 py-1')} value={row.date} disabled={!canEdit}
                                    onChange={(event) => change(row.key, { date: event.target.value })} />
                                <input aria-label={`Text of row ${index + 1}`} className={cn(inputClass, 'flex-1 px-2 py-1 max-md:order-last max-md:basis-full')} value={row.text} disabled={!canEdit}
                                    onChange={(event) => change(row.key, { text: event.target.value })} />
                                <input aria-label={`Amount of row ${index + 1}`} inputMode="decimal" value={row.amount} disabled={!canEdit}
                                    className={cn(inputClass, 'w-32 px-2 py-1 text-right max-md:flex-1', !isAmount(row.amount) && 'border-bad')}
                                    onChange={(event) => change(row.key, { amount: event.target.value })} />
                                {canEdit && <button type="button" aria-label={`Remove row ${index + 1}`} className="inline-flex min-h-10 min-w-9 items-center justify-center rounded-lg text-muted-foreground hover:bg-muted hover:text-foreground"
                                    onClick={() => setRows((current) => current.filter((other) => other.key !== row.key))}><Trash2 className="h-4 w-4" aria-hidden /></button>}
                            </div>
                            {row.doubt && <p className="mt-1 text-sm text-todo">{row.doubt}</p>}
                        </li>
                    ))}
                </ol>
                <div className="mt-4 flex flex-wrap items-center justify-between gap-3">
                    <p role="status" className={cn('font-semibold', balanced ? 'text-foreground' : 'text-todo')}>
                        {!complete ? 'Fill in every date and amount, for example -12.50.' : balanced ? 'The balances add up.' : `The balances do not add up, ${difference} is missing.`}
                    </p>
                    {canEdit && (
                        <div className="flex gap-2">
                            <Button onClick={() => setDiscarding(true)}>Discard file</Button>
                            <Button variant="primary" busy={confirm.isPending} disabled={!balanced} onClick={() => confirm.mutate()}>Import</Button>
                        </div>
                    )}
                </div>
                <ErrorNote error={confirm.error} />
                {discarding && (
                    <Dialog title="Discard this file?" onClose={() => setDiscarding(false)}>
                        <p>Nothing of it is imported, and what you have corrected here is lost. You can upload the file again.</p>
                        <ErrorNote error={discard.error} />
                        <div className="mt-5 flex justify-end gap-2">
                            <Button onClick={() => setDiscarding(false)}>Cancel</Button>
                            <Button variant="danger" busy={discard.isPending} onClick={() => discard.mutate()}>Discard</Button>
                        </div>
                    </Dialog>
                )}
            </Card>
        </div>
    )
}

function PageView({ batchId, page, pages, onPage }: { batchId: string; page: number; pages: number; onPage: (page: number) => void }) {
    const query = useQuery({ queryKey: ['draft', batchId, 'page', page], queryFn: () => getDraftPage(batchId, page), staleTime: Infinity })
    return (
        <Card title={`Page ${page} of ${pages}`} className="xl:sticky xl:top-4" actions={pages > 1 && (
            <span className="flex gap-1">
                <Button aria-label="Previous page" disabled={page <= 1} onClick={() => onPage(page - 1)}><ChevronLeft className="h-4 w-4" aria-hidden /></Button>
                <Button aria-label="Next page" disabled={page >= pages} onClick={() => onPage(page + 1)}><ChevronRight className="h-4 w-4" aria-hidden /></Button>
            </span>
        )}>
            {query.error ? <ErrorNote error={query.error} retry={query.refetch} /> : query.data ? <img src={query.data} alt={`Page ${page} of the statement`} className="w-full rounded border border-border bg-white" /> : <Loading />}
        </Card>
    )
}
