import { Info } from 'lucide-react'
import { Link } from 'react-router'
import { useRequestShape, type RequestParameter, type RequestShape } from '@/api/architecture'
import { ErrorState, Spinner } from '@/components/StatusViews'

const LOCATION_LABEL: Record<RequestParameter['in'], string> = {
  PATH: 'path',
  QUERY: 'query',
  HEADER: 'header',
  COOKIE: 'cookie',
  PART: 'multipart',
}

/** What a request to the endpoint carries, as Spring binds the handler's parameters. */
export function RequestSection({
  snapshotId,
  endpointId,
  explorerHref,
}: {
  snapshotId: string
  endpointId: number
  explorerHref: (nodeId: number) => string
}) {
  const shape = useRequestShape(snapshotId, endpointId)
  return (
    <section aria-labelledby="request-heading" className="flex flex-col gap-3 text-[13px]">
      <h2 id="request-heading" className="text-sm font-medium">
        Request
      </h2>
      {shape.isPending ? (
        <Spinner />
      ) : shape.isError ? (
        <ErrorState message={shape.error.message} onRetry={() => shape.refetch()} />
      ) : (
        <RequestDetail shape={shape.data} explorerHref={explorerHref} />
      )}
    </section>
  )
}

function RequestDetail({ shape, explorerHref }: { shape: RequestShape; explorerHref: (nodeId: number) => string }) {
  const { parameters, body, notes } = shape
  return (
    <>
      {parameters.length === 0 && !body && <p className="text-muted-foreground">No parameters and no request body.</p>}
      {parameters.length > 0 && (
        <div className="overflow-hidden rounded-lg border">
          <table className="w-full" aria-label="Request parameters">
            <thead className="bg-muted/40 text-left text-[11px] text-muted-foreground">
              <tr>
                <th className="px-3 py-1.5 font-medium">Name</th>
                <th className="px-3 py-1.5 font-medium">In</th>
                <th className="px-3 py-1.5 font-medium">Type</th>
                <th className="px-3 py-1.5 font-medium">Required</th>
              </tr>
            </thead>
            <tbody className="divide-y">
              {parameters.map((p, i) => (
                <tr key={`${p.in}:${p.name}:${i}`}>
                  <td className="px-3 py-1.5 font-mono text-xs font-medium">
                    {p.name}
                    {p.javaName && p.javaName !== p.name && (
                      <span className="ml-2 font-normal text-muted-foreground" title="Handler parameter">
                        ← {p.javaName}
                      </span>
                    )}
                  </td>
                  <td className="px-3 py-1.5 text-xs text-muted-foreground">{LOCATION_LABEL[p.in]}</td>
                  <td className="px-3 py-1.5 font-mono text-xs text-muted-foreground">{p.type}</td>
                  <td className="px-3 py-1.5 text-xs">
                    {p.required ? (
                      'required'
                    ) : (
                      <span className="text-muted-foreground">
                        optional
                        {p.defaultValue !== null && (
                          <>
                            {' · default '}
                            <span className="font-mono">{p.defaultValue === '' ? '""' : p.defaultValue}</span>
                          </>
                        )}
                      </span>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {body && (
        <section aria-label="Request body" className="flex flex-col gap-1.5">
          <h3 className="flex flex-wrap items-baseline gap-2 text-xs text-muted-foreground">
            <span className="font-medium">Body</span>
            {body.typeNode ? (
              <Link to={explorerHref(body.typeNode.id)} className="font-mono text-foreground underline-offset-2 hover:underline">
                {body.type}
              </Link>
            ) : (
              <span className="font-mono text-foreground">{body.type}</span>
            )}
            <span>{body.required ? 'required' : 'optional'}</span>
            {shape.endpoint.consumes && <span className="font-mono">{shape.endpoint.consumes}</span>}
          </h3>
          {!body.fieldsKnown ? (
            <p className="text-xs text-muted-foreground">
              The body's properties are not known: its type is a collection, a map or not declared in this repository.
            </p>
          ) : body.fields.length === 0 ? (
            <p className="text-xs text-muted-foreground">The body type declares no properties.</p>
          ) : (
            <ul className="flex flex-col gap-1 rounded-lg border px-3 py-2" aria-label="Body properties">
              {body.fields.map((f) => (
                <li key={f.name} className="flex items-baseline gap-2 font-mono text-xs">
                  <span className="font-medium">{f.name}</span>
                  <span className="truncate text-muted-foreground">{f.type}</span>
                  {f.required && <span className="ml-auto shrink-0 font-sans text-[10.5px]">required</span>}
                </li>
              ))}
            </ul>
          )}
        </section>
      )}
      {notes.length > 0 && (
        <ul aria-label="Request notes" className="flex flex-col gap-1 text-xs text-muted-foreground">
          {notes.map((n) => (
            <li key={n} className="flex items-start gap-1.5">
              <Info className="mt-0.5 size-3.5 shrink-0" aria-hidden="true" />
              {n}
            </li>
          ))}
        </ul>
      )}
    </>
  )
}
