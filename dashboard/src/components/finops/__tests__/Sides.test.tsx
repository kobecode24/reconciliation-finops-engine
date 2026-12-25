import { fireEvent, render, screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { openItem, proposal } from '@/test/data'
import { OpenRow, PairRow, Sides } from '../Sides'

describe('two sides', () => {
    it('one payment for three invoices has one point on the left and three on the right', () => {
        const [bank, invoice] = proposal.members
        const match = { ...proposal, rule: 'AGGREGATE' as const, status: 'CONFIRMED' as const, members: [bank, ...['1', '2', '3'].map((id) => ({ ...invoice, id, counterparty: `Invoice ${id}` }))] }
        const { container } = render(<Sides label="Matched"><PairRow match={match} /></Sides>)
        expect(container.querySelectorAll('.joint line')).toHaveLength(3)
        expect(container.querySelectorAll('.joint i')).toHaveLength(4)
        const row = screen.getAllByRole('row')[1]
        expect(within(row).getAllByRole('cell')[2]).toHaveTextContent(/Invoice 1.*Invoice 2.*Invoice 3/)
        expect(row).toHaveTextContent('One for several')
    })

    it('of 30 payments of one day only a few are shown at first', () => {
        const [bank, invoice] = proposal.members
        const match = { ...proposal, members: [bank, ...Array.from({ length: 30 }, (_, index) => ({ ...invoice, id: `${index}` }))] }
        const { container } = render(<Sides label="Matched"><PairRow match={match} /></Sides>)
        expect(container.querySelectorAll('.entry')).toHaveLength(7)
        fireEvent.click(screen.getByRole('button', { name: 'Show 24 more' }))
        expect(container.querySelectorAll('.entry')).toHaveLength(31)
        expect(container.querySelectorAll('.joint line')).toHaveLength(30)
    })

    it('a payment that is there too often is named by its side', () => {
        const item = { ...openItem('1', 'BANK', 'Fee'), reason: 'SURPLUS' as const }
        render(<Sides label="Open"><OpenRow item={item} /><OpenRow item={{ ...item, side: 'ERP' }} /></Sides>)
        expect(screen.getByText('Paid more often than booked')).toBeVisible()
        expect(screen.getByText('Booked more often than paid')).toBeVisible()
    })

    it('an item without a partner says why, and one with a proposal does not claim that there is none', () => {
        render(<Sides label="Open"><OpenRow item={openItem('1', 'BANK', 'Alpha')} /><OpenRow item={{ ...openItem('2', 'ERP', 'Omega'), matchStatus: 'PROPOSED' }} /></Sides>)
        const [, first, second] = screen.getAllByRole('row')
        expect(first).toHaveTextContent('No partner found')
        expect(first).toHaveTextContent('No candidate')
        expect(second).toHaveTextContent('Waits for a decision')
        expect(second).not.toHaveTextContent('No partner found')
    })
})
