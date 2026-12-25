const KEY = 'reloaded-at'
const missing = new WeakSet<object>()
let reloading = false

/** The file of a page could not be loaded. That is no mistake in the page itself */
export const isMissingFile = (error: unknown) => typeof error === 'object' && error !== null && missing.has(error)

/** Everything is about to be loaded again, so there is nothing to tell anybody yet */
export const isReloading = () => reloading

/**
 * A page is loaded when it is opened. After a release its old file is gone, and only loading everything again helps.
 * If that did not help either, the error is shown: otherwise a server that is away would make it go round for ever.
 */
export function reloadWhenFilesAreGone(target: EventTarget = window, reload = () => window.location.reload()) {
    reloading = false
    target.addEventListener('vite:preloadError', (event) => {
        const error = (event as Event & { payload?: unknown }).payload
        if (typeof error === 'object' && error !== null) missing.add(error)
        // Without a connection the browser would show its own error page instead of ours
        if (!navigator.onLine || Date.now() - Number(sessionStorage.getItem(KEY) ?? 0) < 30_000) return
        sessionStorage.setItem(KEY, String(Date.now()))
        reloading = true
        reload()
    })
}
