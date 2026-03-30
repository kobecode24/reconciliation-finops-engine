/**
 * AuditLogTable Component Tests — Tier 3 #17
 *
 * Verifies:
 * - Column headers rendered (Time, Action, Entity, Entity ID, Actor, Trace ID)
 * - Rows display correct data with formatting
 * - Action badges use correct color classes
 * - Empty state message when no data
 */
import { describe, it, expect } from 'vitest'
import { render, screen } from '@testing-library/react'
import { AuditLogTable } from '../AuditLogTable'
import type { AuditLog } from '@/types/audit'

const mockAuditLogs: AuditLog[] = [
    {
        id: 1,
        action: 'CREATE',
        entityType: 'BATCH',
        entityId: 'b1a2c3d4-e5f6-7890-abcd-ef1234567890',
        actor: 'john.doe',
        beforeState: null,
        afterState: { status: 'PENDING' },
        ipAddress: '192.168.1.10',
        traceId: 'abc123def456ghi789jkl012mno345pq',
        createdAt: new Date(Date.now() - 300_000).toISOString(),
    },
    {
        id: 2,
        action: 'DELETE',
        entityType: 'TRANSACTION',
        entityId: 'f9e8d7c6-b5a4-3210-fedc-ba0987654321',
        actor: 'admin-user',
        beforeState: { matchStatus: 'UNMATCHED' },
        afterState: null,
        ipAddress: '10.0.0.1',
        traceId: 'xyz789abc012def345ghi678jkl901mno',
        createdAt: new Date(Date.now() - 60_000).toISOString(),
    },
]

describe('AuditLogTable', () => {
    it('renders column headers', () => {
        render(<AuditLogTable data={mockAuditLogs} />)

        // Time header has a sort button
        expect(screen.getByText('Time')).toBeInTheDocument()
        expect(screen.getByText('Action')).toBeInTheDocument()
        expect(screen.getByText('Entity')).toBeInTheDocument()
        expect(screen.getByText('Entity ID')).toBeInTheDocument()
        expect(screen.getByText('Actor')).toBeInTheDocument()
        expect(screen.getByText('Trace ID')).toBeInTheDocument()
    })

    it('renders audit log rows with formatted data', () => {
        render(<AuditLogTable data={mockAuditLogs} />)

        // Action badges
        expect(screen.getByText('CREATE')).toBeInTheDocument()
        expect(screen.getByText('DELETE')).toBeInTheDocument()

        // Entity types
        expect(screen.getByText('BATCH')).toBeInTheDocument()
        expect(screen.getByText('TRANSACTION')).toBeInTheDocument()

        // Actor names
        expect(screen.getByText('john.doe')).toBeInTheDocument()
        expect(screen.getByText('admin-user')).toBeInTheDocument()

        // Truncated Entity IDs (first 8 chars + ...)
        expect(screen.getByText('b1a2c3d4...')).toBeInTheDocument()
        expect(screen.getByText('f9e8d7c6...')).toBeInTheDocument()

        // Truncated Trace IDs (first 12 chars + ...)
        expect(screen.getByText('abc123def456...')).toBeInTheDocument()
        expect(screen.getByText('xyz789abc012...')).toBeInTheDocument()
    })

    it('applies correct color classes to action badges', () => {
        render(<AuditLogTable data={mockAuditLogs} />)

        const createBadge = screen.getByText('CREATE')
        expect(createBadge.className).toContain('bg-success')

        const deleteBadge = screen.getByText('DELETE')
        expect(deleteBadge.className).toContain('bg-destructive')
    })

    it('shows "No audit events found" when data is empty', () => {
        render(<AuditLogTable data={[]} />)

        expect(screen.getByText('No audit events found')).toBeInTheDocument()
    })
})
