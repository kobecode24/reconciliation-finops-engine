import type { ReactElement } from 'react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { vi } from 'vitest'
import client from '@/api/client'

/** Renders a page as the application does, at an address like /runs/1 for the route /runs/:runId. */
export function renderPage(page: ReactElement, address = '/', route = '/') {
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    return render(
        <QueryClientProvider client={queryClient}>
            <MemoryRouter initialEntries={[address]}>
                <Routes>
                    <Route path={route} element={page} />
                    <Route path="*" element={<p>other page</p>} />
                </Routes>
            </MemoryRouter>
        </QueryClientProvider>,
    )
}

/** Answers GET requests. Anything a test did not expect fails, instead of silently showing nothing. */
export function answer(routes: Record<string, unknown>) {
    vi.spyOn(client, 'get').mockImplementation((url: string) =>
        url in routes ? Promise.resolve({ data: routes[url] }) : Promise.reject(new Error(`Unexpected GET ${url}`)))
    return vi.spyOn(client, 'post').mockResolvedValue({ data: {} })
}

export const pageOf = <T,>(...content: T[]) =>
    ({ content, page: { size: 20, number: 0, totalElements: content.length, totalPages: 1 } })
