import { cn } from './utils'

export const VARIANTS = {
    primary: 'bg-primary text-primary-foreground hover:bg-primary-hover',
    secondary: 'bg-card text-foreground shadow-[inset_0_0_0_1px_var(--input)] hover:bg-muted',
    danger: 'bg-bad text-bad-foreground hover:opacity-90',
    quiet: 'text-primary hover:bg-muted',
} as const

export function buttonClass(variant: keyof typeof VARIANTS = 'secondary') {
    return cn('inline-flex min-h-10 items-center justify-center gap-2 rounded-lg px-3.5 py-1.5 text-[15px] font-semibold transition-colors duration-150',
        'disabled:cursor-not-allowed disabled:opacity-50 pointer-coarse:min-h-11', VARIANTS[variant])
}

export const inputClass = 'min-h-10 w-full rounded-lg border border-input bg-card px-3 py-1.5 text-[15px] text-foreground placeholder:text-muted-foreground disabled:bg-muted disabled:text-muted-foreground pointer-coarse:min-h-11 pointer-coarse:text-base'

export const linkClass = 'font-semibold text-primary underline-offset-3 hover:underline'
