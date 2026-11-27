/*
 * Node kinds are told apart by a small glyph, not by large colour fields, so the canvas stays calm.
 * Letters follow IDE conventions: C class, I interface, E enum, R record, @ annotation, m method,
 * c constructor, f field.
 */
export const LETTERS: Record<string, { glyph: string; className: string; label: string }> = {
  CLASS: { glyph: 'C', className: 'bg-sky-500/15 text-sky-700 dark:text-sky-300', label: 'Class' },
  INTERFACE: { glyph: 'I', className: 'bg-violet-500/15 text-violet-700 dark:text-violet-300', label: 'Interface' },
  ENUM: { glyph: 'E', className: 'bg-amber-500/15 text-amber-700 dark:text-amber-300', label: 'Enum' },
  RECORD: { glyph: 'R', className: 'bg-emerald-500/15 text-emerald-700 dark:text-emerald-300', label: 'Record' },
  ANNOTATION: { glyph: '@', className: 'bg-rose-500/15 text-rose-700 dark:text-rose-300', label: 'Annotation' },
  METHOD: { glyph: 'm', className: 'bg-foreground/8 text-muted-foreground', label: 'Method' },
  CONSTRUCTOR: { glyph: 'c', className: 'bg-foreground/8 text-muted-foreground', label: 'Constructor' },
  FIELD: { glyph: 'f', className: 'bg-foreground/8 text-muted-foreground', label: 'Field' },
  EXTERNAL: { glyph: 'L', className: 'bg-foreground/8 text-muted-foreground', label: 'Library type' },
}

export const kindLabel = (kind: string) =>
  ({ MODULE: 'Module', PACKAGE: 'Package', LIBRARY: 'Library' })[kind] ?? LETTERS[kind]?.label ?? kind

