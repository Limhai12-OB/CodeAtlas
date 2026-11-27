import type { IssueType, Severity } from '@/api/insights'

export const SEVERITIES: Severity[] = ['HIGH', 'MEDIUM', 'LOW', 'INFO']

export const SEVERITY_STYLES: Record<Severity, { label: string; badge: string; dot: string }> = {
  HIGH: { label: 'High', badge: 'bg-rose-500/15 text-rose-700 dark:text-rose-300', dot: 'bg-rose-500' },
  MEDIUM: { label: 'Medium', badge: 'bg-amber-500/15 text-amber-700 dark:text-amber-300', dot: 'bg-amber-500' },
  LOW: { label: 'Low', badge: 'bg-sky-500/15 text-sky-700 dark:text-sky-300', dot: 'bg-sky-500' },
  INFO: { label: 'Info', badge: 'bg-foreground/8 text-muted-foreground', dot: 'bg-muted-foreground' },
}

export const ISSUE_TYPE_LABELS: Record<IssueType, string> = {
  PACKAGE_CYCLE: 'Package cycle',
  TYPE_CYCLE: 'Type cycle',
  LAYER_VIOLATION: 'Layer violation',
  HIGH_COUPLING: 'High coupling',
  WIDELY_USED: 'Widely used type',
  GOD_CLASS: 'Large class',
  FIELD_INJECTION: 'Field injection',
}
