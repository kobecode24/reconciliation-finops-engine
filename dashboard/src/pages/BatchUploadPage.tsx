import { BatchUploader } from '@/components/batch/BatchUploader'
import { FileSpreadsheet } from 'lucide-react'
import { usePageTitle } from '@/hooks/usePageTitle'

export function BatchUploadPage() {
    usePageTitle('Upload Batch')
    return (
        <div className="mx-auto max-w-3xl space-y-8">
            <div>
                <h1 className="text-3xl font-bold tracking-tight text-foreground">
                    Upload Batch
                </h1>
                <p className="mt-1 text-sm text-muted-foreground">
                    Upload CSV or XLSX files for reconciliation processing
                </p>
            </div>

            <BatchUploader />

            {/* Supported Formats */}
            <div className="rounded-xl border border-border bg-card p-6">
                <h3 className="mb-3 flex items-center gap-2 text-sm font-semibold text-foreground">
                    <FileSpreadsheet className="h-4 w-4 text-primary" />
                    Supported Formats
                </h3>
                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                    <div className="flex items-center gap-3 rounded-lg bg-accent/30 p-3">
                        <span className="h-2 w-2 rounded-full bg-success" />
                        <div>
                            <p className="text-sm font-medium text-foreground">CSV</p>
                            <p className="text-xs text-muted-foreground">
                                Comma-separated values
                            </p>
                        </div>
                    </div>
                    <div className="flex items-center gap-3 rounded-lg bg-accent/30 p-3">
                        <span className="h-2 w-2 rounded-full bg-success" />
                        <div>
                            <p className="text-sm font-medium text-foreground">XLSX</p>
                            <p className="text-xs text-muted-foreground">
                                Microsoft Excel spreadsheets
                            </p>
                        </div>
                    </div>
                </div>
            </div>
        </div>
    )
}
