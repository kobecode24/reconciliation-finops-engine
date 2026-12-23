import { Link } from 'react-router-dom'
import { PageHeader } from '@/components/ui'
import { buttonClass } from '@/lib/styles'

export function NotFoundPage() {
    return (
        <div className="space-y-4">
            <PageHeader title="Page not found" subtitle="The address is wrong or the page has moved." />
            <Link to="/" className={buttonClass('primary')}>To the dashboard</Link>
        </div>
    )
}
