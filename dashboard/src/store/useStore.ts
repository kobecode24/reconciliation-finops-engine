import { create } from 'zustand'

/** Maximum notification queue size (bounded per implementation plan). */
const MAX_NOTIFICATIONS = 50

export interface Notification {
    id: string
    type: string
    title: string
    message: string
    severity: 'info' | 'success' | 'warning' | 'error'
    timestamp: string
    read: boolean
    /** Page that shows the subject */
    path?: string
}

interface AppState {
    // Sidebar
    sidebarOpen: boolean
    toggleSidebar: () => void
    setSidebarOpen: (open: boolean) => void

    // Theme
    theme: 'light' | 'dark'
    toggleTheme: () => void

    // Notifications — bounded queue (Claim G: dedup needs backend notificationId)
    notifications: Notification[]
    unreadCount: number
    addNotification: (n: Omit<Notification, 'id' | 'read'>) => void
    markAllRead: () => void
    clearNotifications: () => void
    incrementUnread: () => void
    resetUnread: () => void
}

let notifCounter = 0

export const useStore = create<AppState>((set) => ({
    // Sidebar
    sidebarOpen: true,
    toggleSidebar: () => set((s) => ({ sidebarOpen: !s.sidebarOpen })),
    setSidebarOpen: (open) => set({ sidebarOpen: open }),

    // Theme — defaults to dark for FinOps
    theme: (localStorage.getItem('theme') as 'light' | 'dark') || 'dark',
    toggleTheme: () =>
        set((s) => {
            const next = s.theme === 'dark' ? 'light' : 'dark'
            localStorage.setItem('theme', next)
            document.documentElement.classList.toggle('dark', next === 'dark')
            return { theme: next }
        }),

    // Notifications — bounded FIFO queue
    notifications: [],
    unreadCount: 0,

    addNotification: (n) =>
        set((s) => {
            const notification: Notification = {
                ...n,
                id: `notif-${Date.now()}-${++notifCounter}`,
                read: false,
            }
            const updated = [notification, ...s.notifications].slice(0, MAX_NOTIFICATIONS)
            return {
                notifications: updated,
                unreadCount: s.unreadCount + 1,
            }
        }),

    markAllRead: () =>
        set((s) => ({
            notifications: s.notifications.map((n) => ({ ...n, read: true })),
            unreadCount: 0,
        })),

    clearNotifications: () => set({ notifications: [], unreadCount: 0 }),

    incrementUnread: () => set((s) => ({ unreadCount: s.unreadCount + 1 })),
    resetUnread: () => set({ unreadCount: 0 }),
}))

