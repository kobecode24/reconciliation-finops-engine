import { Link } from 'react-router-dom'
import { Home } from 'lucide-react'

export function NotFoundPage() {
    return (
        <div className="flex h-[60vh] flex-col items-center justify-center text-center">
            <p className="text-7xl font-bold text-primary/20">404</p>
            <h2 className="mt-4 text-xl font-semibold text-foreground">
                Page not found
            </h2>
            <p className="mt-2 text-sm text-muted-foreground">
                The page you're looking for doesn't exist.
            </p>
            <Link
                to="/"
                className="mt-6 inline-flex items-center gap-2 rounded-lg bg-primary px-4 py-2 text-sm font-medium text-primary-foreground transition-colors hover:bg-primary/90"
            >
                <Home className="h-4 w-4" />
                Back to Dashboard
            </Link>
        </div>
    )
}
