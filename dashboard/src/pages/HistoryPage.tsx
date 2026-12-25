import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useSearchParams } from 'react-router-dom'
import { getHistory } from '@/api/finops'
import type { Transaction } from '@/api/types'
import { Amount } from '@/components/finops/shared'
import { Badge, Button, Card, ErrorNote, Loading, PageHeader } from '@/components/ui'
import { cn } from '@/lib/utils'
import { useUserName } from '@/hooks/useLookups'
import { formatDay, formatTime } from '@/lib/format'
import { inputClass } from '@/lib/styles'

export function HistoryPage() {
    const [params, setParams] = useSearchParams()
    const id = params.get('id') ?? ''
    const [input, setInput] = useState(id)
    const userName = useUserName()
    const query = useQuery({ queryKey: ['history', id], queryFn: () => getHistory(id), enabled: !!id })
    return (
        <div className="space-y-6">
            <PageHeader title="Transaction history" subtitle="Every version of a transaction, and when this system believed it. Corrections never overwrite anything." />
            <form className="flex max-w-xl gap-2" onSubmit={(event) => { event.preventDefault(); setParams({ id: input.trim() }) }}>
                <input aria-label="Transaction id" required pattern="\s*[0-9a-fA-F-]{36}\s*" title="The id of a transaction" placeholder="Transaction id" className={inputClass}
                    value={input} onChange={(event) => setInput(event.target.value)} />
                <Button type="submit" variant="primary">Show</Button>
            </form>
            {!id && <p className="text-muted-foreground">Open an item under Open items and choose "All versions", or enter an id.</p>}
            <ErrorNote error={query.error} retry={query.refetch} />
            {id && query.isPending && <Loading />}
            {query.data && (
                <ol className="space-y-4">
                    {query.data.map((version, index) => {
                        const before: Transaction | undefined = query.data[index + 1]
                        const differs = (key: keyof Transaction) => before !== undefined && before[key] !== version[key]
                        const mark = (key: keyof Transaction) => cn('break-words', differs(key) && 'rounded-sm bg-todo-soft px-1 font-semibold text-todo')
                        return (
                            <li key={version.id}>
                                <Card title={version.correctedBy ? `Corrected by ${userName(version.correctedBy)}` : 'As imported'}
                                    actions={version.systemTo === null ? <Badge tone="good">Current</Badge> : <Badge>Replaced</Badge>}>
                                    {version.correctionReason && <p className="mb-3">{version.correctionReason}</p>}
                                    <dl className="grid grid-cols-2 gap-3 sm:grid-cols-4">
                                        <div><dt className="text-sm text-muted-foreground">Amount</dt><dd><span className={mark('amount')}><Amount value={version.amount} currency={version.currency} /></span></dd></div>
                                        <div><dt className="text-sm text-muted-foreground">Date</dt><dd><span className={mark('date')}>{formatDay(version.date)}</span></dd></div>
                                        <div><dt className="text-sm text-muted-foreground">Reference</dt><dd><span className={mark('reference')}>{version.reference ?? '—'}</span></dd></div>
                                        <div><dt className="text-sm text-muted-foreground">Counterparty</dt><dd><span className={mark('counterparty')}>{version.counterparty ?? '—'}</span></dd></div>
                                    </dl>
                                    <p className="mt-3 text-sm text-muted-foreground">
                                        Valid in this system from {formatTime(version.systemFrom)}{version.systemTo && ` until ${formatTime(version.systemTo)}`}
                                    </p>
                                </Card>
                            </li>
                        )
                    })}
                </ol>
            )}
        </div>
    )
}
