import type { Outcome } from '@/api/testing'

/** Display order: what needs attention first. */
export const OUTCOMES: Outcome[] = ['FAILED', 'ERROR', 'WARNING', 'NEEDS_AUTH', 'INCONCLUSIVE', 'PASSED', 'SKIPPED']

export const OUTCOME_STYLES: Record<Outcome, { label: string; badge: string; dot: string; hint: string }> = {
  FAILED: {
    label: 'Failed',
    badge: 'bg-rose-500/15 text-rose-700 dark:text-rose-300',
    dot: 'bg-rose-500',
    hint: 'Server error (5xx)',
  },
  ERROR: {
    label: 'Error',
    badge: 'bg-rose-500/15 text-rose-700 dark:text-rose-300',
    dot: 'bg-rose-700',
    hint: 'No answer: connection refused or timed out',
  },
  WARNING: {
    label: 'Warning',
    badge: 'bg-amber-500/15 text-amber-700 dark:text-amber-300',
    dot: 'bg-amber-500',
    hint: 'Answered, but not as the analysis expects',
  },
  NEEDS_AUTH: {
    label: 'Needs auth',
    badge: 'bg-violet-500/15 text-violet-700 dark:text-violet-300',
    dot: 'bg-violet-500',
    hint: '401, 403 or a redirect to a login page',
  },
  INCONCLUSIVE: {
    label: 'Inconclusive',
    badge: 'bg-sky-500/15 text-sky-700 dark:text-sky-300',
    dot: 'bg-sky-500',
    hint: 'The generated sample was rejected (e.g. 400, or 404 for a made-up id)',
  },
  PASSED: {
    label: 'Passed',
    badge: 'bg-emerald-500/15 text-emerald-700 dark:text-emerald-300',
    dot: 'bg-emerald-500',
    hint: 'Answered with 2xx/3xx and the declared content type',
  },
  SKIPPED: {
    label: 'Skipped',
    badge: 'bg-foreground/8 text-muted-foreground',
    dot: 'bg-muted-foreground',
    hint: 'Not sent',
  },
}
