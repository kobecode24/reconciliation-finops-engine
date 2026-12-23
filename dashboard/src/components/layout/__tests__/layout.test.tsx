import { act, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { useStore } from '@/store/useStore'
import { Header } from '../Header'
import { Sidebar } from '../Sidebar'

const auth = { roles: ['finops-maker'], displayName: 'jane', tenant: 'acme', accessToken: 'token-1', signoutRedirect: vi.fn() }
vi.mock('@/hooks/useAuth', () => ({ useAuth: () => auth }))

interface Config {
    connectHeaders: Record<string, string>
    onConnect: () => void
}
const stomp = vi.hoisted(() => ({ config: undefined as unknown, subscribe: vi.fn(), activate: vi.fn(), deactivate: vi.fn(() => Promise.resolve()) }))
vi.mock('@stomp/stompjs', () => ({
    Client: class {
        subscribe = stomp.subscribe
        activate = stomp.activate
        deactivate = stomp.deactivate
        constructor(config: unknown) { stomp.config = config }
    },
}))

const show = (element: React.ReactElement) => render(
    <QueryClientProvider client={new QueryClient()}><MemoryRouter>{element}</MemoryRouter></QueryClientProvider>)

beforeEach(() => {
    auth.roles = ['finops-maker']
    useStore.setState({ sidebarOpen: true, notifications: [], unreadCount: 0 })
})

describe('Sidebar', () => {
    it('shows history and audit log only to auditors and admins', () => {
        const { unmount } = show(<Sidebar />)
        expect(screen.getByRole('link', { name: 'Reconciliations' })).toBeVisible()
        expect(screen.queryByRole('link', { name: 'Audit log' })).toBeNull()
        unmount()
        auth.roles = ['finops-auditor']
        show(<Sidebar />)
        expect(screen.getByRole('link', { name: 'Audit log' })).toBeVisible()
        expect(screen.getByRole('link', { name: 'History' })).toBeVisible()
    })

    it('keeps the names of the links when it is collapsed', () => {
        show(<Sidebar />)
        fireEvent.click(screen.getByRole('button', { name: 'Collapse menu' }))
        expect(screen.queryByText('Open items')).toBeNull()
        expect(screen.getByRole('link', { name: 'Open items' })).toBeVisible()
    })
})

describe('Header', () => {
    it('listens to the topic of the own organization and links to the subject', () => {
        const { unmount } = show(<Header />)
        const config = stomp.config as Config
        expect(screen.getByText('Offline')).toBeVisible()
        expect(config.connectHeaders.Authorization).toBe('Bearer token-1')
        act(() => config.onConnect())
        expect(screen.getByText('Live')).toBeVisible()
        expect(stomp.subscribe.mock.calls[0][0]).toBe('/topic/tenants/acme')

        const body = JSON.stringify({ id: '1', type: 'RUN_COMPLETED', title: 'Reconciliation completed', message: 'March', severity: 'success', path: '/runs/r1', timestamp: new Date().toISOString() })
        act(() => (stomp.subscribe.mock.calls[0][1] as (frame: { body: string }) => void)({ body }))
        fireEvent.click(screen.getByRole('button', { name: 'Notifications' }))
        expect(screen.getByRole('link', { name: /Reconciliation completed/ })).toHaveAttribute('href', '/runs/r1')
        unmount()
        expect(stomp.deactivate).toHaveBeenCalled()
    })

    it('signs out', () => {
        show(<Header />)
        fireEvent.click(screen.getByRole('button', { name: 'Sign out' }))
        expect(auth.signoutRedirect).toHaveBeenCalled()
    })
})
