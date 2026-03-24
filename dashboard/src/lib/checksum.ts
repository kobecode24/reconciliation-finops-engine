/**
 * Calculate SHA-256 checksum of a File using the Web Crypto API.
 * Used before presigned URL uploads for integrity verification.
 */
export async function sha256Checksum(file: File): Promise<string> {
    const buffer = await file.arrayBuffer()
    const hashBuffer = await crypto.subtle.digest('SHA-256', buffer)
    const hashArray = Array.from(new Uint8Array(hashBuffer))
    return hashArray.map((b) => b.toString(16).padStart(2, '0')).join('')
}
