/**
 * NotFoundPage Tests — Tier 3 #16
 *
 * Verifies:
 * - 404 text and heading rendered
 * - "Back to Dashboard" link points to "/"
 */
import { describe, it, expect } from 'vitest'
import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { NotFoundPage } from '../NotFoundPage'

function renderWithRouter() {
    return render(
        <MemoryRouter>
            <NotFoundPage />
        </MemoryRouter>
    )
}

describe('NotFoundPage', () => {
    it('renders 404 error code and descriptive heading', () => {
        renderWithRouter()

        expect(screen.getByText('404')).toBeInTheDocument()
        expect(screen.getByText('Page not found')).toBeInTheDocument()
        expect(
            screen.getByText("The page you're looking for doesn't exist.")
        ).toBeInTheDocument()
    })

    it('provides a link back to the dashboard', () => {
        renderWithRouter()

        const link = screen.getByRole('link', { name: /back to dashboard/i })
        expect(link).toBeInTheDocument()
        expect(link).toHaveAttribute('href', '/')
    })
})
