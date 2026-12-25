import { useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { decide } from '@/api/finops'
import type { Match } from '@/api/types'
import { Button, ErrorNote } from '@/components/ui'
import { formatCurrency } from '@/lib/currency'
import { TextDialog } from './shared'

/** Why it was proposed, and the two answers of the second person */
export function Decide({ match, canDecide, children }: { match: Match; canDecide: boolean; children?: React.ReactNode }) {
    const queryClient = useQueryClient()
    const [rejecting, setRejecting] = useState(false)
    const approve = useMutation({ mutationFn: () => decide(match.id, true, ''), onSuccess: () => queryClient.invalidateQueries() })
    return (
        <div className="space-y-3">
            <div className="flex flex-wrap items-end justify-between gap-x-6 gap-y-3">
                <div className="min-w-0 flex-1 basis-64 text-muted-foreground">
                    {match.discrepancy && <p className="font-semibold text-todo">Difference {formatCurrency(match.residual, match.currency)}</p>}
                    {match.reason && <p className="max-w-[75ch] break-words">{match.reason}</p>}
                    {children}
                </div>
                {canDecide && (
                    <div className="flex gap-2 max-md:w-full max-md:*:flex-1">
                        <Button onClick={() => setRejecting(true)}>Reject</Button>
                        <Button variant="primary" busy={approve.isPending} onClick={() => approve.mutate()}>Approve</Button>
                    </div>
                )}
            </div>
            <ErrorNote error={approve.error} />
            {rejecting && (
                <TextDialog title="Reject this proposal" label="Reason" confirm="Reject" danger
                    onConfirm={(note) => decide(match.id, false, note)} onClose={() => setRejecting(false)} />
            )}
        </div>
    )
}
