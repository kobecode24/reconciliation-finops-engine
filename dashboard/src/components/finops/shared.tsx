import { useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { download } from '@/api/finops'
import type { Match } from '@/api/types'
import { Button, Dialog, ErrorNote, Field } from '@/components/ui'
import { formatCurrency } from '@/lib/currency'
import { cn } from '@/lib/utils'
import { Download } from 'lucide-react'
import { inputClass } from '@/lib/styles'

export function Amount({ value, currency }: { value: string; currency: string }) {
    return <span className={cn('whitespace-nowrap tabular-nums', value.startsWith('-') && 'text-red-700 dark:text-red-400')}>{formatCurrency(value, currency)}</span>
}

/** The transactions of a match, bank on the left and ledger on the right. */
export function MatchMembers({ match }: { match: Match }) {
    return (
        <div className="grid gap-3 sm:grid-cols-2">
            {(['BANK', 'ERP'] as const).map((side) => (
                <div key={side}>
                    <p className="mb-1 text-xs font-medium text-muted-foreground">{side === 'BANK' ? 'Bank' : 'Ledger'}</p>
                    <ul className="space-y-1">
                        {match.members.filter((member) => member.side === side).map((member) => (
                            <li key={member.id} title={`${member.fileName}, line ${member.rowNumber}`} className="rounded-lg bg-muted/50 px-3 py-2 text-sm">
                                <div className="flex justify-between gap-3">
                                    <span className="truncate font-medium">{member.counterparty ?? member.reference ?? '—'}</span>
                                    <Amount value={member.amount} currency={member.currency} />
                                </div>
                                <div className="flex justify-between gap-3 text-xs text-muted-foreground">
                                    <span className="truncate">{member.reference ?? 'No reference'}</span>
                                    <span className="whitespace-nowrap">{member.date}</span>
                                </div>
                            </li>
                        ))}
                    </ul>
                </div>
            ))}
        </div>
    )
}

/** Asks for a text and then does something: reject, unmatch, settle, sign off and so on. */
export function TextDialog({ title, label, confirm, required = true, danger, onConfirm, onClose, children }: {
    title: string
    label: string
    confirm: string
    required?: boolean
    danger?: boolean
    onConfirm: (text: string) => Promise<unknown>
    onClose: () => void
    children?: React.ReactNode
}) {
    const [text, setText] = useState('')
    const queryClient = useQueryClient()
    const mutation = useMutation({
        mutationFn: () => onConfirm(text.trim()),
        onSuccess: () => {
            void queryClient.invalidateQueries()
            onClose()
        },
    })
    return (
        <Dialog title={title} onClose={onClose}>
            <form className="space-y-4" onSubmit={(event) => { event.preventDefault(); mutation.mutate() }}>
                {children}
                <Field label={label}>
                    {(id) => <textarea id={id} rows={3} maxLength={2000} className={inputClass} value={text} autoFocus
                        onChange={(event) => setText(event.target.value)} />}
                </Field>
                <ErrorNote error={mutation.error} />
                <div className="flex justify-end gap-2">
                    <Button onClick={onClose}>Cancel</Button>
                    <Button type="submit" variant={danger ? 'danger' : 'primary'} busy={mutation.isPending}
                        disabled={required && !text.trim()}>{confirm}</Button>
                </div>
            </form>
        </Dialog>
    )
}

export function DownloadButton({ path, children }: { path: string; children: React.ReactNode }) {
    const mutation = useMutation({ mutationFn: () => download(path) })
    return (
        <>
            <Button busy={mutation.isPending} onClick={() => mutation.mutate()}>
                <Download className="h-4 w-4" aria-hidden /> {children}
            </Button>
            <ErrorNote error={mutation.error} />
        </>
    )
}
