import { cn } from '@/lib/utils'

/** CodeAtlas mark: three components converging on a shared dependency. */
export function LogoMark({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 32 32" aria-hidden="true" className={cn('size-6', className)}>
      <rect width="32" height="32" rx="7" className="fill-foreground/[0.06]" />
      <path
        d="M10 11l6 5m0 0l6-5m-6 5v6"
        className="stroke-primary"
        strokeWidth="2"
        fill="none"
        strokeLinecap="round"
      />
      <g className="fill-foreground/85">
        <circle cx="10" cy="10" r="3" />
        <circle cx="22" cy="10" r="3" />
        <circle cx="16" cy="23" r="3" />
      </g>
      <circle cx="16" cy="16" r="2.5" className="fill-primary" />
    </svg>
  )
}

export function Logo({ className }: { className?: string }) {
  return (
    <span className={cn('inline-flex items-center gap-2 font-semibold tracking-tight', className)}>
      <LogoMark />
      <span>CodeAtlas</span>
    </span>
  )
}
