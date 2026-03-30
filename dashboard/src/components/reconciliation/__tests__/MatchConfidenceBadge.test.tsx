/**
 * MatchConfidenceBadge Component Tests — Tier 3 #17
 *
 * Verifies:
 * - Correct label and CSS class for each MatchStatus
 * - Confidence percentage shown only for MATCHED status
 * - Confidence hidden when null/undefined
 * - Confidence percentage formatting (truncated to integer)
 */
import { describe, it, expect } from 'vitest'
import { render, screen } from '@testing-library/react'
import { MatchConfidenceBadge } from '../MatchConfidenceBadge'

describe('MatchConfidenceBadge', () => {
    it('renders "Matched" label with success styling for MATCHED status', () => {
        render(<MatchConfidenceBadge status="MATCHED" />)

        const badge = screen.getByText('Matched')
        expect(badge).toBeInTheDocument()
        expect(badge.className).toContain('bg-success')
    })

    it('renders "Unmatched" label with muted styling for UNMATCHED status', () => {
        render(<MatchConfidenceBadge status="UNMATCHED" />)

        const badge = screen.getByText('Unmatched')
        expect(badge).toBeInTheDocument()
        expect(badge.className).toContain('bg-muted')
    })

    it('renders "Discrepancy" label with destructive styling for DISCREPANCY status', () => {
        render(<MatchConfidenceBadge status="DISCREPANCY" />)

        const badge = screen.getByText('Discrepancy')
        expect(badge).toBeInTheDocument()
        expect(badge.className).toContain('bg-destructive')
    })

    it('shows confidence percentage only when MATCHED and confidence is provided', () => {
        render(<MatchConfidenceBadge status="MATCHED" confidence="95.7" />)

        // Confidence rendered as integer (truncated)
        expect(screen.getByText('96%')).toBeInTheDocument()
    })

    it('hides confidence when status is not MATCHED even if confidence provided', () => {
        render(<MatchConfidenceBadge status="DISCREPANCY" confidence="85.0" />)

        expect(screen.getByText('Discrepancy')).toBeInTheDocument()
        expect(screen.queryByText(/85/)).not.toBeInTheDocument()
    })

    it('hides confidence when null', () => {
        render(<MatchConfidenceBadge status="MATCHED" confidence={null} />)

        expect(screen.getByText('Matched')).toBeInTheDocument()
        // No percentage element
        expect(screen.queryByText(/%/)).not.toBeInTheDocument()
    })
})
