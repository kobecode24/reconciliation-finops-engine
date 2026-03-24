import { create } from 'zustand'

interface AppState {
    // Sidebar
    sidebarOpen: boolean
    toggleSidebar: () => void
    setSidebarOpen: (open: boolean) => void

    // Theme
    theme: 'light' | 'dark'
    toggleTheme: () => void

    // Notifications
    unreadCount: number
    incrementUnread: () => void
    resetUnread: () => void
}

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

    // Notifications
    unreadCount: 0,
    incrementUnread: () => set((s) => ({ unreadCount: s.unreadCount + 1 })),
    resetUnread: () => set({ unreadCount: 0 }),
}))
