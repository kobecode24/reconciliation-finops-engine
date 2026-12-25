import { fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter, useLocation } from 'react-router-dom'
import { expect, it } from 'vitest'
import { useFilter } from '../useFilter'

const USUAL = { status: 'OPEN', search: '' }

function List() {
    const { filter, page, change, setPage } = useFilter(USUAL)
    return (
        <>
            <output>{`${filter.status} ${filter.search} ${page} ${useLocation().search}`}</output>
            <button onClick={() => setPage(2)}>third page</button>
            <button onClick={() => change({ status: 'CLOSED' })}>closed</button>
            <button onClick={() => change({ status: 'OPEN' })}>usual</button>
        </>
    )
}

it('keeps the filter and the page in the address, and begins with the first page after a change', () => {
    render(<MemoryRouter initialEntries={['/?search=bank']}><List /></MemoryRouter>)
    const shown = screen.getByRole('status')
    expect(shown).toHaveTextContent('OPEN bank 0 ?search=bank')
    fireEvent.click(screen.getByText('third page'))
    expect(shown).toHaveTextContent('OPEN bank 2 ?search=bank&page=3')
    fireEvent.click(screen.getByText('closed'))
    expect(shown).toHaveTextContent('CLOSED bank 0 ?search=bank&status=CLOSED')
    fireEvent.click(screen.getByText('usual'))
    expect(shown).toHaveTextContent('OPEN bank 0 ?search=bank')
})
