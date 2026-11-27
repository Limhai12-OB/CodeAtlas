import type { Severity } from '@/api/insights'
import { SEVERITY_STYLES } from '@/lib/issues'
import { cn } from '@/lib/utils'

export function SeverityBadge({ severity, className }: { severity: Severity; className?: string }) {
  return (
    <span className={cn('inline-block w-16 shrink-0 rounded px-1 py-0.5 text-center text-[10.5px] font-semibold', SEVERITY_STYLES[severity].badge, className)}>
      {SEVERITY_STYLES[severity].label}
    </span>
  )
}
