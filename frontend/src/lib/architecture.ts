/** Labels and colours for architecture concepts shared by the explorer, API explorer and dependency views. */

export const EDGE_KIND_LABELS: Record<string, string> = {
  CALLS: 'Calls',
  REFERENCES: 'References',
  EXTENDS: 'Extends',
  IMPLEMENTS: 'Implements',
  IMPORTS: 'Imports',
  INJECTS: 'Injects',
  ASSOCIATES: 'JPA association',
  EXPOSES: 'Exposes endpoint',
  MAPS_TO: 'Maps to table',
  // Request-flow steps (API Explorer)
  IMPLEMENTED_BY: 'Implemented by',
  MANAGES: 'Manages entity',
}

export const edgeKindLabel = (kind: string) => EDGE_KIND_LABELS[kind] ?? kind

export const ROLE_LABELS: Record<string, string> = {
  CONTROLLER: 'Controller',
  CONTROLLER_ADVICE: 'Controller advice',
  SERVICE: 'Service',
  REPOSITORY: 'Repository',
  COMPONENT: 'Component',
  CONFIGURATION: 'Configuration',
  APPLICATION: 'Application',
  ENTITY: 'Entity',
  EMBEDDABLE: 'Embeddable',
  MAPPED_SUPERCLASS: 'Mapped superclass',
}

export const roleLabel = (role: string) => ROLE_LABELS[role] ?? role

/** One hue per architectural layer, used as a thin stripe so kind glyphs stay the primary signal. */
export const LAYERS: Record<string, { label: string; stripe: string; dot: string }> = {
  web: { label: 'Web', stripe: 'border-l-sky-500', dot: 'bg-sky-500' },
  service: { label: 'Service', stripe: 'border-l-violet-500', dot: 'bg-violet-500' },
  persistence: { label: 'Persistence', stripe: 'border-l-amber-500', dot: 'bg-amber-500' },
  domain: { label: 'Domain', stripe: 'border-l-emerald-500', dot: 'bg-emerald-500' },
  config: { label: 'Configuration', stripe: 'border-l-slate-400', dot: 'bg-slate-400' },
  component: { label: 'Component', stripe: 'border-l-zinc-400', dot: 'bg-zinc-400' },
}

export const HTTP_METHOD_STYLES: Record<string, string> = {
  GET: 'bg-sky-500/15 text-sky-700 dark:text-sky-300',
  POST: 'bg-emerald-500/15 text-emerald-700 dark:text-emerald-300',
  PUT: 'bg-amber-500/15 text-amber-700 dark:text-amber-300',
  PATCH: 'bg-orange-500/15 text-orange-700 dark:text-orange-300',
  DELETE: 'bg-rose-500/15 text-rose-700 dark:text-rose-300',
}

export const httpMethodStyle = (method: string) => HTTP_METHOD_STYLES[method] ?? 'bg-foreground/8 text-muted-foreground'

/** How a handler parameter is bound, from its Spring annotations. */
export function parameterBinding(annotations: { name: string; attributes: Record<string, string> }[]): {
  binding: string
  name?: string
  required?: boolean
} {
  const known: Record<string, string> = {
    PathVariable: 'path',
    RequestParam: 'query',
    RequestBody: 'body',
    RequestHeader: 'header',
    CookieValue: 'cookie',
    ModelAttribute: 'model',
    RequestPart: 'part',
  }
  for (const a of annotations) {
    const binding = known[a.name]
    if (binding) {
      const raw = a.attributes.value ?? a.attributes.name
      const required = a.attributes.required
      return {
        binding,
        name: raw?.replace(/^"|"$/g, ''),
        required: required === undefined ? undefined : required !== 'false',
      }
    }
  }
  return { binding: 'other' }
}
