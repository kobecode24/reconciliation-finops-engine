import { useEffect, useId, useRef, useState, type ReactNode } from 'react'
import { cn } from '@/lib/utils'

/** A button that opens a panel below it. Escape, a click outside and leaving it with the keyboard close it. */
export function Popover({ label, description, id, icon, buttonClass, panelClass, children }: {
    label: string; description?: string; id?: string; icon: ReactNode; buttonClass?: string; panelClass?: string; children: (close: () => void) => ReactNode
}) {
    const [open, setOpen] = useState(false)
    const box = useRef<HTMLDivElement>(null)
    const button = useRef<HTMLButtonElement>(null)
    const panelId = useId()

    useEffect(() => {
        if (!open) return
        const outside = (event: Event) => { if (!box.current?.contains(event.target as Node)) setOpen(false) }
        const escape = (event: KeyboardEvent) => {
            if (event.key !== 'Escape') return
            setOpen(false)
            button.current?.focus()
        }
        document.addEventListener('mousedown', outside)
        document.addEventListener('focusin', outside)
        document.addEventListener('keydown', escape)
        return () => {
            document.removeEventListener('mousedown', outside)
            document.removeEventListener('focusin', outside)
            document.removeEventListener('keydown', escape)
        }
    }, [open])

    return (
        <div className="relative" ref={box}>
            <button ref={button} id={id} type="button" aria-label={label} aria-description={description} aria-expanded={open} aria-controls={open ? panelId : undefined} onClick={() => setOpen(!open)}
                className={cn('relative inline-flex min-h-10 min-w-10 items-center justify-center gap-2 rounded-lg hover:bg-shell-active aria-expanded:bg-shell-active', buttonClass)}>
                {icon}
            </button>
            {open && (
                <div id={panelId} className={cn('fixed inset-x-2 top-16 z-50 max-h-[calc(100dvh-5rem)] overflow-y-auto rounded-xl bg-card text-foreground shadow-[0_0_0_1px_var(--border),0_12px_32px_rgb(0_0_0/0.25)] md:absolute md:inset-x-auto md:top-full md:right-0 md:mt-2 md:w-96', panelClass)}>
                    {children(() => setOpen(false))}
                </div>
            )}
        </div>
    )
}
