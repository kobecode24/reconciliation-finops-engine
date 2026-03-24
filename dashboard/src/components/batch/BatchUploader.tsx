import { useCallback, useState } from 'react'
import { useDropzone } from 'react-dropzone'
import { useQueryClient } from '@tanstack/react-query'
import { sha256Checksum } from '@/lib/checksum'
import { requestPresignedUrl, confirmUpload } from '@/services/batchService'
import axios from 'axios'
import {
    Upload,
    FileSpreadsheet,
    CheckCircle2,
    XCircle,
    Loader2,
    Shield,
} from 'lucide-react'
import { cn } from '@/lib/utils'

type UploadStep = 'idle' | 'hashing' | 'requesting' | 'uploading' | 'confirming' | 'done' | 'error'

export function BatchUploader() {
    const queryClient = useQueryClient()
    const [step, setStep] = useState<UploadStep>('idle')
    const [progress, setProgress] = useState(0)
    const [error, setError] = useState<string | null>(null)
    const [fileName, setFileName] = useState<string | null>(null)

    const handleUpload = useCallback(
        async (file: File) => {
            setFileName(file.name)
            setError(null)

            try {
                // Step 1 — SHA-256 Checksum
                setStep('hashing')
                setProgress(10)
                const checksum = await sha256Checksum(file)

                // Step 2 — Request Presigned URL (Control Plane)
                setStep('requesting')
                setProgress(25)
                const { presignedUrl, batchId } = await requestPresignedUrl({
                    fileName: file.name,
                    fileSize: file.size,
                    contentType: file.type || 'text/csv',
                    sha256Checksum: checksum,
                })

                // Step 3 — Direct PUT to MinIO/S3 (Data Plane)
                setStep('uploading')
                await axios.put(presignedUrl, file, {
                    headers: {
                        'Content-Type': file.type || 'text/csv',
                    },
                    onUploadProgress: (e) => {
                        const pct = e.total ? Math.round((e.loaded / e.total) * 100) : 0
                        setProgress(25 + Math.round(pct * 0.65)) // 25-90%
                    },
                })

                // Step 4 — Confirm upload
                setStep('confirming')
                setProgress(95)
                await confirmUpload(batchId)

                setStep('done')
                setProgress(100)
                queryClient.invalidateQueries({ queryKey: ['batches'] })
                queryClient.invalidateQueries({ queryKey: ['batchStats'] })
            } catch (err: unknown) {
                setStep('error')
                const msg =
                    err instanceof Error ? err.message : 'Upload failed. Please try again.'
                setError(msg)
            }
        },
        [queryClient]
    )

    const onDrop = useCallback(
        (acceptedFiles: File[]) => {
            if (acceptedFiles.length > 0) {
                handleUpload(acceptedFiles[0])
            }
        },
        [handleUpload]
    )

    const { getRootProps, getInputProps, isDragActive } = useDropzone({
        onDrop,
        accept: {
            'text/csv': ['.csv'],
            'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet': ['.xlsx'],
        },
        maxFiles: 1,
        maxSize: 100 * 1024 * 1024, // 100MB
        disabled: step !== 'idle' && step !== 'done' && step !== 'error',
    })

    const reset = () => {
        setStep('idle')
        setProgress(0)
        setError(null)
        setFileName(null)
    }

    const stepLabels: Record<UploadStep, string> = {
        idle: 'Drag & drop your file here',
        hashing: 'Computing SHA-256 checksum...',
        requesting: 'Requesting secure upload URL...',
        uploading: 'Uploading directly to secure storage...',
        confirming: 'Confirming upload...',
        done: 'Upload complete!',
        error: 'Upload failed',
    }

    return (
        <div className="space-y-4">
            {/* Drop Zone */}
            <div
                {...getRootProps()}
                className={cn(
                    'group relative overflow-hidden rounded-xl border-2 border-dashed p-12 text-center transition-all cursor-pointer',
                    isDragActive
                        ? 'border-primary bg-primary/5 scale-[1.01]'
                        : step === 'done'
                            ? 'border-success/50 bg-success/5'
                            : step === 'error'
                                ? 'border-destructive/50 bg-destructive/5'
                                : 'border-border bg-card hover:border-primary/50 hover:bg-accent/30'
                )}
            >
                <input {...getInputProps()} />

                <div className="flex flex-col items-center gap-4">
                    {step === 'done' ? (
                        <div className="rounded-2xl bg-success/10 p-4">
                            <CheckCircle2 className="h-8 w-8 text-success" />
                        </div>
                    ) : step === 'error' ? (
                        <div className="rounded-2xl bg-destructive/10 p-4">
                            <XCircle className="h-8 w-8 text-destructive" />
                        </div>
                    ) : step !== 'idle' ? (
                        <div className="rounded-2xl bg-primary/10 p-4">
                            <Loader2 className="h-8 w-8 animate-spin text-primary" />
                        </div>
                    ) : (
                        <div className="rounded-2xl bg-primary/10 p-4 transition-transform group-hover:scale-110">
                            <Upload className="h-8 w-8 text-primary" />
                        </div>
                    )}

                    <div>
                        <p className="text-lg font-semibold text-foreground">
                            {stepLabels[step]}
                        </p>
                        {step === 'idle' && (
                            <p className="mt-1 text-sm text-muted-foreground">
                                or click to browse • CSV, XLSX up to 100MB
                            </p>
                        )}
                        {fileName && step !== 'idle' && (
                            <p className="mt-1 text-sm text-muted-foreground">
                                <FileSpreadsheet className="mr-1 inline h-3.5 w-3.5" />
                                {fileName}
                            </p>
                        )}
                        {error && (
                            <p className="mt-2 text-sm text-destructive">{error}</p>
                        )}
                    </div>
                </div>

                {/* Progress Bar */}
                {step !== 'idle' && step !== 'done' && step !== 'error' && (
                    <div className="mt-6 overflow-hidden rounded-full bg-muted">
                        <div
                            className="h-2 rounded-full bg-primary transition-all duration-500 ease-out"
                            style={{ width: `${progress}%` }}
                        />
                    </div>
                )}
            </div>

            {/* Reset / New Upload */}
            {(step === 'done' || step === 'error') && (
                <button
                    onClick={reset}
                    className="w-full rounded-lg border border-border bg-card px-4 py-2.5 text-sm font-medium text-foreground transition-colors hover:bg-accent"
                >
                    Upload another file
                </button>
            )}

            {/* Security Notice */}
            <div className="flex items-start gap-3 rounded-xl border border-border bg-card p-4">
                <Shield className="mt-0.5 h-5 w-5 text-primary shrink-0" />
                <div className="text-xs text-muted-foreground">
                    <p className="font-medium text-foreground">Presigned URL Upload</p>
                    <p className="mt-1">
                        Files are uploaded directly to secure object storage via time-limited,
                        cryptographically signed URLs. Your file never passes through the
                        application server, ensuring backend thread availability and data
                        isolation.
                    </p>
                </div>
            </div>
        </div>
    )
}
