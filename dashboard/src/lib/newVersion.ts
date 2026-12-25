const KEY = 'reloaded-at'

/**
 * A page is loaded when it is opened. After a release its old file is gone, and only loading everything again helps.
 * If that did not help either, the error is shown: otherwise a server that is away would make it go round for ever.
 */
export function reloadWhenFilesAreGone(target: EventTarget = window, reload = () => window.location.reload()) {
    target.addEventListener('vite:preloadError', (event) => {
        if (Date.now() - Number(sessionStorage.getItem(KEY) ?? 0) < 30_000) return
        sessionStorage.setItem(KEY, String(Date.now()))
        event.preventDefault()
        reload()
    })
}
