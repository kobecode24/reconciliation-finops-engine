import { useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Download } from 'lucide-react'
import { download } from '@/api/finops'
import { Button, Dialog, ErrorNote, Field } from '@/components/ui'
import { formatCurrency } from '@/lib/currency'
import { inputClass } from '@/lib/styles'
import { cn } from '@/lib/utils'

/** Money that goes out is no error, so it is not red. The sign says it */
export function Amount({ value, currency, strong }: { value: string; currency: string; strong?: boolean }) {
    return <span className={cn('text-right whitespace-nowrap', strong && 'font-semibold')}>{formatCurrency(value, currency)}</span>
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
                {!mutation.isPending && <Download className="h-4 w-4" aria-hidden />} {children}
            </Button>
            <ErrorNote error={mutation.error} />
        </>
    )
}
