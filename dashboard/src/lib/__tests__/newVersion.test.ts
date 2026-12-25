import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { isMissingFile, isReloading, reloadWhenFilesAreGone } from '../newVersion'

const failed = (payload: unknown) => Object.assign(new Event('vite:preloadError', { cancelable: true }), { payload })

beforeEach(() => sessionStorage.clear())
afterEach(() => vi.restoreAllMocks())

it('loads the program again once, and not for ever', () => {
    const target = new EventTarget()
    const reload = vi.fn()
    reloadWhenFilesAreGone(target, reload)
    expect(isReloading()).toBe(false)
    const error = new TypeError('Failed to fetch dynamically imported module')
    // The error has to go on: otherwise the page would continue without its part
    expect(target.dispatchEvent(failed(error))).toBe(true)
    expect(isReloading()).toBe(true)
    target.dispatchEvent(failed(new TypeError('again')))
    expect(reload).toHaveBeenCalledTimes(1)
    expect(isMissingFile(error)).toBe(true)
    expect(isMissingFile(new Error('a real mistake'))).toBe(false)

    // The same after the page was loaded again
    reloadWhenFilesAreGone(target, reload)
    expect(isReloading()).toBe(false)
})

it('stays where it is without a connection', () => {
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    const target = new EventTarget()
    const reload = vi.fn()
    reloadWhenFilesAreGone(target, reload)
    const error = new TypeError('Failed to fetch')
    target.dispatchEvent(failed(error))
    expect(reload).not.toHaveBeenCalled()
    expect(isMissingFile(error)).toBe(true)
})
