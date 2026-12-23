import '@testing-library/jest-dom/vitest'
import { afterEach, vi } from 'vitest'
import { cleanup } from '@testing-library/react'

// jsdom knows the dialog element, but not how to open it
HTMLDialogElement.prototype.showModal = function () { this.open = true }

afterEach(() => {
    cleanup()
    vi.clearAllMocks()
})
