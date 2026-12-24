import { render, screen } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { nextReset } from '@/lib/format'
import { ResetNote } from '../ResetNote'

afterEach(() => {
    delete window.FINOPS_CONFIG
    vi.resetModules()
})

it('finds the next reset today or tomorrow', () => {
    expect(nextReset('03:00', new Date('2026-12-31T02:59:59Z')).toISOString()).toBe('2026-12-31T03:00:00.000Z')
    expect(nextReset('03:00', new Date('2026-12-31T03:00:00Z')).toISOString()).toBe('2027-01-01T03:00:00.000Z')
})

it('is shown on the public demo only', async () => {
    const { container } = render(<ResetNote />)
    expect(container).toBeEmptyDOMElement()

    window.FINOPS_CONFIG = { resetAt: '03:00' }
    vi.resetModules()
    const demo = await import('../ResetNote')
    render(<demo.ResetNote />)
    expect(screen.getByText(/reset every night/)).toBeInTheDocument()
})
