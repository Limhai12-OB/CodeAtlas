import type { DependencyUnit } from '@/api/architecture'

/**
 * Short unit labels: the common package prefix is removed ("com.acme.shop.web" → "web"); the shared prefix
 * is returned so the page can still say where the units live. Types keep their simple names.
 */
export function shortLabels(units: DependencyUnit[]): { labels: Map<number, string>; prefix: string } {
  const labels = new Map<number, string>()
  const packages = units.filter((u) => u.kind === 'PACKAGE' && u.qualifiedName)
  let prefix = ''
  if (packages.length > 1) {
    const split = packages.map((u) => u.qualifiedName!.split('.'))
    const first = split[0]!
    let common = 0
    while (common < first.length && split.every((s) => s[common] === first[common])) common++
    prefix = first.slice(0, common).join('.')
  }
  for (const u of units) {
    if (u.kind === 'PACKAGE' && prefix && u.qualifiedName) {
      const rest = u.qualifiedName.slice(prefix.length).replace(/^\./, '')
      labels.set(u.id, rest || u.qualifiedName.split('.').pop()!)
    } else {
      labels.set(u.id, u.name)
    }
  }
  return { labels, prefix }
}

/** Cell shade: logarithmic in the number of relationships, so a few heavy cells do not wash out the rest. */
export function cellIntensity(relationships: number, max: number): number {
  if (relationships <= 0 || max <= 0) return 0
  return 0.18 + 0.72 * (Math.log1p(relationships) / Math.log1p(max))
}
