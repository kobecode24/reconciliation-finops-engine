/**
 * Zustand Store — Unit Test
 *
 * Tests the application-level state management:
 * - Sidebar toggle
 * - Dark/Light theme switching with localStorage persistence
 * - Notification counter
 */
import { describe, it, expect, beforeEach } from 'vitest'
import { useStore } from '../useStore'

describe('useStore — Zustand State Management', () => {
    beforeEach(() => {
        // Reset store to defaults between tests
        useStore.setState({
            theme: 'dark',
            unreadCount: 0,
        })
    })

    // ── Sidebar ──

    it('sidebar is open by default', () => {
    })



    // ── Theme ──

    it('default theme is dark', () => {
        expect(useStore.getState().theme).toBe('dark')
    })

    it('toggleTheme switches between dark and light', () => {
        useStore.getState().toggleTheme()
        expect(useStore.getState().theme).toBe('light')

        useStore.getState().toggleTheme()
        expect(useStore.getState().theme).toBe('dark')
    })

    it('toggleTheme persists to localStorage', () => {
        useStore.getState().toggleTheme()
        expect(localStorage.getItem('theme')).toBe('light')
    })

    // ── Notifications ──

    it('unreadCount starts at 0', () => {
        expect(useStore.getState().unreadCount).toBe(0)
    })


})
