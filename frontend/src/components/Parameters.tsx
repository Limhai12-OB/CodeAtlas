import type { NodeDetail } from '@/api/graph'
import { parameterBinding } from '@/lib/architecture'

/** Parameters with their Spring binding (path variable, query parameter, request body, ...). */
export function Parameters({ parameters }: { parameters: NodeDetail['parameters'] }) {
  return (
    <section aria-label="Parameters" className="flex flex-col gap-1.5">
      <h3 className="text-xs font-medium text-muted-foreground">Parameters</h3>
      <ul className="flex flex-col gap-1">
        {parameters.map((p) => {
          const { binding, name, required } = parameterBinding(p.annotations)
          return (
            <li key={p.name} className="flex items-baseline gap-2 font-mono text-xs">
              <span className="font-medium">{p.name}</span>
              <span className="truncate text-muted-foreground" title={p.resolvedType}>
                {p.type}
                {p.varArgs ? '…' : ''}
              </span>
              {binding !== 'other' && (
                <span className="ml-auto shrink-0 rounded border px-1 font-sans text-[10.5px] text-muted-foreground">
                  {binding}
                  {name && name !== p.name ? ` "${name}"` : ''}
                  {required === false ? ' · optional' : ''}
                </span>
              )}
            </li>
          )
        })}
      </ul>
    </section>
  )
}
