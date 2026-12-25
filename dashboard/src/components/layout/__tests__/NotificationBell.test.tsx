/**
 * NotificationBell Component Tests — Tier 2 #10 (Missed Alerts Prevention)
 *
 * Verifies:
 * - Badge shows unread count
 * - Badge hidden when count is zero
 * - Toggle opens/closes dropdown
 * - Notification items display in dropdown
 * - Mark all read resets unread count
 */
import { MemoryRouter } from 'react-router-dom'
import { describe, it, expect, beforeEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { NotificationBell } from '../NotificationBell'
import { useStore } from '@/store/useStore'

describe('NotificationBell', () => {
    // Reset Zustand store between tests
    beforeEach(() => {
        useStore.setState({
            notifications: [],
            unreadCount: 0,
        })
    })

    it('hides badge when unread count is zero', () => {
        render(<MemoryRouter><NotificationBell /></MemoryRouter>)

        const bell = document.getElementById('notification-bell')!
        // No badge span should be present
        expect(bell.querySelector('span')).toBeNull()
    })

    it('shows badge with unread count', () => {
        useStore.getState().addNotification({
            type: 'BATCH_COMPLETED',
            title: 'Batch Complete',
            message: 'Batch batch-001 reconciliation finished',
            severity: 'success',
            timestamp: new Date().toISOString(),
        })
        useStore.getState().addNotification({
            type: 'DISCREPANCY',
            title: 'Discrepancy Found',
            message: '15 transactions flagged',
            severity: 'warning',
            timestamp: new Date().toISOString(),
        })

        render(<MemoryRouter><NotificationBell /></MemoryRouter>)

        expect(screen.getByRole('button', { name: 'Notifications' })).toHaveAttribute('aria-description', '2 unread')
    })

    it('toggles dropdown on click', () => {
        useStore.getState().addNotification({
            type: 'INFO',
            title: 'Test Notification',
            message: 'This is a test',
            severity: 'info',
            timestamp: new Date().toISOString(),
        })

        render(<MemoryRouter><NotificationBell /></MemoryRouter>)

        // Dropdown initially closed
        expect(screen.queryByText('Notifications')).not.toBeInTheDocument()

        // Open dropdown via bell button
        fireEvent.click(document.getElementById('notification-bell')!)
        expect(screen.getByText('Notifications')).toBeInTheDocument()

        // Notification item visible
        expect(screen.getByText('Test Notification')).toBeInTheDocument()
    })

    it('displays "No notifications yet" when list is empty', () => {
        render(<MemoryRouter><NotificationBell /></MemoryRouter>)

        fireEvent.click(document.getElementById('notification-bell')!)

        expect(screen.getByText('No notifications yet')).toBeInTheDocument()
    })

    it('marks all as read when button is clicked', () => {
        useStore.getState().addNotification({
            type: 'BATCH_COMPLETED',
            title: 'Batch Done',
            message: 'Finished',
            severity: 'success',
            timestamp: new Date().toISOString(),
        })

        render(<MemoryRouter><NotificationBell /></MemoryRouter>)

        // Verify unread badge shows
        expect(screen.getByRole('button', { name: 'Notifications' })).toHaveAttribute('aria-description', '1 unread')

        // Open dropdown and click mark-all-read
        fireEvent.click(document.getElementById('notification-bell')!)
        fireEvent.click(screen.getByTitle('Mark all as read'))

        // Unread count in store should be 0
        expect(useStore.getState().unreadCount).toBe(0)
    })
})
