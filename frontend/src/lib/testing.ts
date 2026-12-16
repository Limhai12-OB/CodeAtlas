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

/** Auth schemes in use for the Authorization header (IANA registry plus the common `Token`/`ApiKey`). */
const KNOWN_SCHEMES = new Set([
  'bearer', 'basic', 'digest', 'token', 'apikey', 'negotiate', 'ntlm', 'dpop', 'hoba', 'mutual', 'aws4-hmac-sha256',
])

/** A JSON Web Token: three base64url parts, the first a JSON header (`{"` encodes as `eyJ`). */
const JWT = /^eyJ[\w-]*\.[\w-]+\.[\w-]*$/

export interface CleanedAuthValue {
  /** The value to send. */
  value: string
  /** What was changed, in words, for a note under the field. */
  fixes: string[]
  /** A likely mistake that is not fixed automatically, such as a misspelled scheme. */
  warning: string | null
}

/**
 * Tidies a pasted auth header value: trims it and, for Authorization, drops a pasted `Authorization:` prefix,
 * removes a repeated scheme (`Bearer Bearer x`), removes whitespace inside the credentials and adds `Bearer` to a bare
 * JWT. An unknown scheme is only warned about: guessing a fix could send the wrong credentials.
 */
export function cleanAuthValue(name: string, raw: string): CleanedAuthValue {
  const fixes: string[] = []
  let value = raw.trim()
  if (value !== raw && value) fixes.push('trimmed spaces')
  if (name.trim().toLowerCase() !== 'authorization' || !value) return { value, fixes, warning: null }

  const prefixed = /^authorization\s*:\s*/i.exec(value)
  if (prefixed) {
    value = value.slice(prefixed[0].length)
    fixes.push('removed the pasted “Authorization:” name')
  }

  let parts = value.split(/\s+/)
  if (parts.length === 1) {
    if (JWT.test(value)) {
      fixes.push('added “Bearer” before the token')
      return { value: `Bearer ${value}`, fixes, warning: null }
    }
    return { value, fixes, warning: null }
  }

  let repeated = false
  while (parts.length > 2 && parts[0]!.toLowerCase() === parts[1]!.toLowerCase()) {
    parts = parts.slice(1)
    repeated = true
  }
  const [scheme = '', ...rest] = parts
  if (repeated) fixes.push(`removed a repeated “${scheme}”`)
  const credentials = rest.join('')
  if (rest.length > 1) fixes.push('removed spaces inside the token')
  value = `${scheme} ${credentials}`

  const warning = KNOWN_SCHEMES.has(scheme.toLowerCase())
    ? null
    : `“${scheme}” is not a known auth scheme${JWT.test(credentials) ? '. A token like this one is usually sent as “Bearer <token>”' : ''}.`
  return { value, fixes, warning }
}

/** Results that got an answer, and how many of those were 401 Unauthorized. */
export function unauthorizedShare(results: { statusCode: number | null }[]) {
  const answered = results.filter((r) => r.statusCode != null).length
  const unauthorized = results.filter((r) => r.statusCode === 401).length
  return { answered, unauthorized }
}
