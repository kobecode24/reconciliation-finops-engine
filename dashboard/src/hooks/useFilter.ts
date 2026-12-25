import { useCallback } from 'react'
import { useSearchParams } from 'react-router-dom'

/**
 * The filter and the page of a list, kept in the address: they are still there after "Back", and can be sent to a
 * colleague. Values that are the usual ones are left out.
 */
export function useFilter<T extends Record<string, string>>(usual: T) {
    const [params, setParams] = useSearchParams()
    const filter = Object.fromEntries(Object.entries(usual).map(([key, value]) => [key, params.get(key) ?? value])) as T
    const page = Math.max(0, Math.floor(Number(params.get('page') ?? 1) || 1) - 1)

    const write = useCallback((change: Record<string, string>) => setParams((current) => {
        const next = new URLSearchParams(current)
        for (const [key, value] of Object.entries(change)) {
            if (value === (usual[key] ?? '')) next.delete(key)
            else next.set(key, value)
        }
        return next
    }, { replace: true }), [setParams, usual])

    return {
        filter, page,
        change: (part: Partial<T>) => write({ ...(part as Record<string, string>), page: '' }),
        setPage: (number: number) => write({ page: number === 0 ? '' : String(number + 1) }),
    }
}
