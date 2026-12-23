import { useState } from 'react'
import { useDropzone, type FileRejection } from 'react-dropzone'
import { useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { CheckCircle2, Loader2, Upload } from 'lucide-react'
import { uploadFile, type UploadTarget } from '@/api/finops'
import { errorMessage } from '@/api/client'
import { ErrorNote } from '@/components/ui'
import { cn } from '@/lib/utils'

const EXTENSIONS = ['.csv', '.xlsx', '.pdf', '.sta', '.mt940', '.940', '.xml', '.camt053', '.camt052', '.camt054', '.bai', '.bai2',
    '.ret', '.rem', '.ach', '.nacha', '.aba', '.cemtext', '.cfonb', '.afb']
const MAX_SIZE = 50 * 1024 * 1024

interface Item {
    name: string
    progress: number
    batchId?: string
    error?: string
}

function rejectionMessage({ file, errors }: FileRejection): string {
    const tooLarge = errors.some((error) => error.code === 'file-too-large')
    return `${file.name}: ${tooLarge ? 'larger than 50 MB' : 'this file type is not supported'}`
}

export function FileUpload({ target, label = 'Drop files here or click to choose', disabled }: {
    target: UploadTarget; label?: string; disabled?: boolean
}) {
    const queryClient = useQueryClient()
    const [items, setItems] = useState<Item[]>([])
    const [rejected, setRejected] = useState<string>()

    const update = (index: number, change: Partial<Item>) =>
        setItems((current) => current.map((item, i) => (i === index ? { ...item, ...change } : item)))

    const upload = async (files: File[]) => {
        const start = items.length
        setItems((current) => [...current, ...files.map((file) => ({ name: file.name, progress: 0 }))])
        await Promise.all(files.map(async (file, i) => {
            try {
                const batchId = await uploadFile(file, target, (progress) => update(start + i, { progress }))
                update(start + i, { batchId, progress: 100 })
            } catch (error) {
                update(start + i, { error: errorMessage(error) })
            }
        }))
        void queryClient.invalidateQueries({ queryKey: ['batches'] })
    }

    const { getRootProps, getInputProps, isDragActive } = useDropzone({
        accept: { 'application/octet-stream': EXTENSIONS },
        maxSize: MAX_SIZE,
        disabled,
        onDrop: (accepted, rejections) => {
            setRejected(rejections.length ? rejections.map(rejectionMessage).join('. ') : undefined)
            void upload(accepted)
        },
    })

    return (
        <div className="space-y-2">
            <div {...getRootProps()} className={cn(
                'flex cursor-pointer flex-col items-center gap-2 rounded-xl border-2 border-dashed border-border p-6 text-center text-sm text-muted-foreground transition-colors hover:border-primary',
                isDragActive && 'border-primary bg-primary/5', disabled && 'cursor-not-allowed opacity-50 hover:border-border')}>
                <input {...getInputProps()} aria-label={label} />
                <Upload className="h-6 w-6" aria-hidden />
                <span>{label}</span>
            </div>
            <ErrorNote error={rejected} />
            {items.length > 0 && (
                <ul className="space-y-1 text-sm">
                    {items.map((item, index) => (
                        <li key={index} className="rounded-lg bg-muted/50 px-3 py-2">
                            {item.error ? <ErrorNote error={`${item.name}: ${item.error}`} /> : (
                                <div className="flex items-center justify-between gap-3">
                                    <span className="truncate">{item.name}</span>
                                    {item.batchId ? (
                                        <Link to={`/batch/${item.batchId}`} className="flex items-center gap-1 whitespace-nowrap text-xs text-primary hover:underline">
                                            <CheckCircle2 className="h-4 w-4 text-success" aria-hidden /> Uploaded, see import
                                        </Link>
                                    ) : (
                                        <span className="flex items-center gap-1 text-xs text-muted-foreground">
                                            <Loader2 className="h-4 w-4 animate-spin" aria-hidden /> {item.progress}%
                                        </span>
                                    )}
                                </div>
                            )}
                        </li>
                    ))}
                </ul>
            )}
        </div>
    )
}
