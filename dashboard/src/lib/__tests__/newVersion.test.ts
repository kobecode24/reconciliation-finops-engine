import { expect, it, vi } from 'vitest'
import { reloadWhenFilesAreGone } from '../newVersion'

it('loads the program again once, and not for ever', () => {
    sessionStorage.clear()
    const target = new EventTarget()
    const reload = vi.fn()
    reloadWhenFilesAreGone(target, reload)
    const failed = () => new Event('vite:preloadError', { cancelable: true })
    expect(target.dispatchEvent(failed())).toBe(false)
    expect(target.dispatchEvent(failed())).toBe(true)
    expect(reload).toHaveBeenCalledTimes(1)
})
