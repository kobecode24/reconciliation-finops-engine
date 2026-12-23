import { useQuery } from '@tanstack/react-query'
import { listAccounts, listUsers } from '@/api/finops'

/** Names for the user ids in all answers. */
export function useUserName(): (id: string | null | undefined) => string {
    const { data } = useQuery({ queryKey: ['users'], queryFn: listUsers, staleTime: 5 * 60_000 })
    return (id) => {
        if (!id) return '—'
        if (id === 'system') return 'System'
        if (id === 'synthesis') return 'Demo data'
        if (id === 'sftp') return 'SFTP pickup'
        return data?.find((user) => user.id === id)?.name ?? id
    }
}

export function useAccounts() {
    return useQuery({ queryKey: ['accounts'], queryFn: listAccounts, staleTime: 60_000 })
}
