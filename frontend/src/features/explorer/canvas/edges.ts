/** Geometry, colours and wording for relationship lines (shared by the canvas, legend and inspector). */

const CORNER = 6

/** Line colours per role; the legend in the canvas uses the same variables. */
export const EDGE_COLORS = {
  out: 'var(--primary)',
  in: 'var(--color-amber-500)',
  focus: 'var(--primary)',
  idle: 'var(--muted-foreground)',
  library: 'color-mix(in oklch, var(--muted-foreground) 45%, transparent)',
} as const

/** SVG path through orthogonal points with rounded corners; label sits at the middle of the route. */
export function roundedPath(points: { x: number; y: number }[]): [string, number, number] {
  let d = `M ${points[0]!.x} ${points[0]!.y}`
  for (let i = 1; i < points.length - 1; i++) {
    const prev = points[i - 1]!
    const p = points[i]!
    const next = points[i + 1]!
    const inLen = Math.hypot(p.x - prev.x, p.y - prev.y)
    const outLen = Math.hypot(next.x - p.x, next.y - p.y)
    const r = Math.min(CORNER, inLen / 2, outLen / 2)
    const a = { x: p.x - ((p.x - prev.x) / (inLen || 1)) * r, y: p.y - ((p.y - prev.y) / (inLen || 1)) * r }
    const b = { x: p.x + ((next.x - p.x) / (outLen || 1)) * r, y: p.y + ((next.y - p.y) / (outLen || 1)) * r }
    d += ` L ${a.x} ${a.y} Q ${p.x} ${p.y} ${b.x} ${b.y}`
  }
  const last = points[points.length - 1]!
  d += ` L ${last.x} ${last.y}`

  // Midpoint along the polyline.
  const lengths = points.slice(1).map((p, i) => Math.hypot(p.x - points[i]!.x, p.y - points[i]!.y))
  let remaining = lengths.reduce((a, b) => a + b, 0) / 2
  for (let i = 0; i < lengths.length; i++) {
    if (remaining <= lengths[i]!) {
      const t = lengths[i] === 0 ? 0 : remaining / lengths[i]!
      const a = points[i]!
      const b = points[i + 1]!
      return [d, a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t]
    }
    remaining -= lengths[i]!
  }
  return [d, last.x, last.y]
}

/** "3 calls, 1 reference" */
export function describeKinds(kinds: Record<string, number>): string {
  const names: Record<string, [string, string]> = {
    CALLS: ['call', 'calls'],
    REFERENCES: ['reference', 'references'],
    IMPORTS: ['import', 'imports'],
    EXTENDS: ['extends', 'extends'],
    IMPLEMENTS: ['implements', 'implements'],
    INJECTS: ['injection', 'injections'],
    ASSOCIATES: ['JPA association', 'JPA associations'],
  }
  return Object.entries(kinds)
    .sort((a, b) => b[1] - a[1])
    .map(([k, n]) => `${n} ${(names[k] ?? [k.toLowerCase(), k.toLowerCase()])[n === 1 ? 0 : 1]}`)
    .join(', ')
}

/**
 * Arrowhead as a plain filled path. SVG `marker-end` looks the same but is repainted per edge on every
 * zoom step; with ~700 edges that alone dropped zooming from 120 to ~24 fps (measured in M5).
 */
export function arrowHead(tip: { x: number; y: number }, from: { x: number; y: number }, length: number, half: number): string {
  const len = Math.hypot(tip.x - from.x, tip.y - from.y) || 1
  const dx = (tip.x - from.x) / len
  const dy = (tip.y - from.y) / len
  const bx = tip.x - dx * length
  const by = tip.y - dy * length
  return `M ${tip.x} ${tip.y} L ${bx - dy * half} ${by + dx * half} L ${bx + dy * half} ${by - dx * half} Z`
}

/** Line thickness grows (logarithmically) with the number of relationships a line stands for. */
export function lineWidth(relationships: number): number {
  return Math.min(4, 1 + Math.log2(Math.max(1, relationships)) * 0.55)
}
