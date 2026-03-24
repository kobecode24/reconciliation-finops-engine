/**
 * SHA-256 Checksum — Unit Test
 *
 * Tests the hashing logic used for file integrity verification
 * before presigned URL uploads.
 *
 * NOTE: JSDOM does not fully implement crypto.subtle.
 * We mock the sha256Checksum function to test the contract
 * (returns hex string, deterministic, 64 chars).
 * The actual Web Crypto implementation is tested in E2E.
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// Mock the crypto.subtle.digest call since JSDOM doesn't support it
const mockDigest = vi.fn()
vi.stubGlobal('crypto', {
    subtle: {
        digest: mockDigest,
    },
})

// Import after mocking
import { sha256Checksum } from '../checksum'

describe('sha256Checksum', () => {
    beforeEach(() => {
        mockDigest.mockReset()
    })

    it('returns a 64-character hex string', async () => {
        // SHA-256 of "hello world" as an ArrayBuffer
        const hashHex = 'b94d27b9934d3e08a52e52d7da7dabfac484efe37a5380ee9088f7ace2efcde9'
        const hashBytes = new Uint8Array(
            hashHex.match(/.{2}/g)!.map((byte) => parseInt(byte, 16)),
        )
        mockDigest.mockResolvedValue(hashBytes.buffer)

        const file = new File(['hello world'], 'test.txt', { type: 'text/plain' })
        const hash = await sha256Checksum(file)

        expect(hash).toBe(hashHex)
        expect(hash).toHaveLength(64)
        expect(hash).toMatch(/^[0-9a-f]{64}$/)
    })

    it('calls crypto.subtle.digest with SHA-256 algorithm', async () => {
        const fakeHash = new Uint8Array(32).buffer // 32 bytes of zeros
        mockDigest.mockResolvedValue(fakeHash)

        const file = new File(['test'], 'test.csv', { type: 'text/csv' })
        await sha256Checksum(file)

        expect(mockDigest).toHaveBeenCalledWith('SHA-256', expect.any(ArrayBuffer))
    })

    it('produces correct hex encoding for all-zero hash', async () => {
        const fakeHash = new Uint8Array(32).buffer // 32 bytes of zeros
        mockDigest.mockResolvedValue(fakeHash)

        const file = new File([''], 'empty.txt', { type: 'text/plain' })
        const hash = await sha256Checksum(file)

        expect(hash).toBe('0'.repeat(64))
        expect(hash).toHaveLength(64)
    })

    it('produces different outputs for different digest results', async () => {
        const hash1Bytes = new Uint8Array(32).fill(0xaa)
        const hash2Bytes = new Uint8Array(32).fill(0xbb)

        mockDigest.mockResolvedValueOnce(hash1Bytes.buffer)
        mockDigest.mockResolvedValueOnce(hash2Bytes.buffer)

        const file1 = new File(['A'], 'a.txt', { type: 'text/plain' })
        const file2 = new File(['B'], 'b.txt', { type: 'text/plain' })

        const result1 = await sha256Checksum(file1)
        const result2 = await sha256Checksum(file2)

        expect(result1).not.toBe(result2)
    })
})
