import type { SnapshotView } from '@/api/analyses'
import { shortSha } from '@/lib/format'

const STAGE_LABELS: Record<string, string> = {
  FETCH: 'Fetch sources',
  EXTRACT: 'Extract archive',
  INVENTORY: 'Inventory & structure',
}

export const stageLabel = (stage: string) => STAGE_LABELS[stage] ?? stage

/** "main @ 3aae6cc", "shop.zip", ... */
export function runOrigin(run: SnapshotView): string {
  if (run.commitSha) return `${run.ref ?? 'commit'} @ ${shortSha(run.commitSha)}`
  if (run.ref) return run.ref
  return run.sourceLabel ?? 'Analysis'
}
