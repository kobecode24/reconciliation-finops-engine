import axios, { AxiosError, type AxiosResponse } from 'axios'
import { describe, expect, it, vi } from 'vitest'
import client, { errorMessage } from '../client'
import { download, listBreaks, uploadFile } from '../finops'

const failure = (status: number, data: unknown = {}) =>
    new AxiosError('failed', undefined, undefined, undefined, { status, data } as AxiosResponse)

describe('errorMessage', () => {
    it.each([
        [failure(409, { detail: 'Already decided' }), 'Already decided'],
        [failure(413, { message: 'Too large' }), 'Too large'],
        [failure(429), 'Too many requests. Wait a minute and try again.'],
        [new AxiosError('Network Error'), 'The server cannot be reached.'],
        [new Error('plain'), 'plain'],
        ['odd', 'Something went wrong.'],
    ])('%s', (error, text) => expect(errorMessage(error)).toBe(text))
})

describe('requests', () => {
    it('leave out empty filters', async () => {
        const get = vi.spyOn(client, 'get').mockResolvedValue({ data: {} })
        await listBreaks({ status: 'OPEN', assignee: '', overdue: false, reason: undefined })
        expect(get).toHaveBeenCalledWith('/breaks', { params: { status: 'OPEN', overdue: false } })
    })

    it('upload to the storage and confirm afterwards', async () => {
        const order: string[] = []
        vi.spyOn(client, 'post').mockImplementation((url) => {
            order.push(url)
            return Promise.resolve({ data: { batchId: 'b1', presignedUrl: 'http://storage/x' } })
        })
        const put = vi.spyOn(axios, 'put').mockImplementation((url) => { order.push(url); return Promise.resolve({}) })
        const file = new File(['abc'], 'a.csv')
        expect(await uploadFile(file, { accountId: 'a1', side: 'BANK' }, () => {})).toBe('b1')
        expect(order).toEqual(['/batches/initiate', 'http://storage/x', '/batches/b1/confirm'])
        expect(put.mock.calls[0][2]?.headers).toBeUndefined() // the token must not go to the storage
    })

    it('carry the token of the login', async () => {
        vi.restoreAllMocks()
        const adapter = vi.fn((config) => Promise.resolve({ data: {}, status: 200, statusText: '', headers: {}, config }))
        await client.get('/x', { adapter })
        expect(adapter.mock.calls[0][0].headers.Authorization).toBeUndefined()
        localStorage.setItem('oidc.user:finops', JSON.stringify({ access_token: 'secret' }))
        await client.get('/x', { adapter })
        expect(adapter.mock.calls[1][0].headers.Authorization).toBe('Bearer secret')
        localStorage.clear()
    })

    it('hand a downloaded file to the browser under the name the server gave it', async () => {
        vi.spyOn(client, 'get').mockResolvedValue({ data: new Blob(), headers: { 'content-disposition': 'attachment; filename="report.pdf"' } })
        URL.createObjectURL = vi.fn(() => 'blob:x')
        URL.revokeObjectURL = vi.fn()
        const names: string[] = []
        vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) { names.push(this.download) })
        await download('/runs/1/report.pdf')
        expect(names).toEqual(['report.pdf'])
        expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:x')
    })
})
