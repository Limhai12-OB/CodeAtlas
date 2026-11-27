import type { InventorySummary, SnapshotView } from '@/api/analyses'
import { shortSha } from '@/lib/format'

const STAGE_LABELS: Record<string, string> = {
  FETCH: 'Fetch sources',
  EXTRACT: 'Extract archive',
  INVENTORY: 'Inventory & structure',
  PARSE: 'Parse Java sources',
  RESOLVE: 'Resolve relationships',
  FRAMEWORKS: 'Detect Spring roles & endpoints',
  PERSIST: 'Store graph & sources',
}

export const stageLabel = (stage: string) => STAGE_LABELS[stage] ?? stage

/** "main @ 3aae6cc", "shop.zip", ... */
export function runOrigin(run: SnapshotView): string {
  if (run.commitSha) return `${run.ref ?? 'commit'} @ ${shortSha(run.commitSha)}`
  if (run.ref) return run.ref
  return run.sourceLabel ?? 'Analysis'
}

type LanguageCount = InventorySummary['languages'][number]

/**
 * Top {@code limit} languages by file count; everything else is folded into a single "Other" row
 * (merged with the inventory's own "Other" language so it never appears twice).
 */
export function groupLanguages(languages: LanguageCount[], limit: number): LanguageCount[] {
  const named = languages.filter((l) => l.language !== 'Other')
  const other = languages.filter((l) => l.language === 'Other').concat(named.slice(limit))
  const top = named.slice(0, limit)
  if (other.length === 0) return top
  return [
    ...top,
    other.reduce((acc, l) => ({ language: 'Other', files: acc.files + l.files, bytes: acc.bytes + l.bytes }), {
      language: 'Other',
      files: 0,
      bytes: 0,
    }),
  ]
}
