import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { DependencyUnit, DependencyView } from '@/api/architecture'
import { project, PROJECT_ID, snapshot } from '@/test/fixtures'
import { renderRoute } from '@/test/render'
import { server, testUser } from '@/test/server'
import { cellIntensity, shortLabels } from './labels'

const unit = (id: number, name: string, extra: Partial<DependencyUnit> = {}): DependencyUnit => ({
  id,
  key: `package:${name}`,
  kind: 'PACKAGE',
  name,
  qualifiedName: name,
  types: 3,
  abstractTypes: 0,
  afferent: 1,
  efferent: 1,
  instability: 0.5,
  abstractness: 0,
  distance: 0.5,
  cycle: -1,
  ...extra,
})

// domain <- repo <- (service <-> config) <- web
const packages: DependencyView = {
  level: 'PACKAGE',
  units: [
    unit(1, 'com.acme.domain', { afferent: 3, efferent: 0, instability: 0, distance: 1 }),
    unit(2, 'com.acme.repo'),
    unit(3, 'com.acme.config', { cycle: 0 }),
    unit(4, 'com.acme.service', { cycle: 0, distance: 0.2 }),
    unit(5, 'com.acme.web', { afferent: 0, efferent: 2, instability: 1, distance: 0 }),
    unit(6, 'com.acme.system', { afferent: 0, efferent: 0, instability: null, distance: null }),
  ],
  cells: [
    { source: 2, target: 1, relationships: 2, occurrences: 4, kinds: { REFERENCES: 2 }, inCycle: false },
    { source: 3, target: 4, relationships: 1, occurrences: 1, kinds: { INJECTS: 1 }, inCycle: true },
    { source: 4, target: 3, relationships: 2, occurrences: 2, kinds: { IMPORTS: 1, REFERENCES: 1 }, inCycle: true },
    { source: 4, target: 2, relationships: 3, occurrences: 6, kinds: { CALLS: 3 }, inCycle: false },
    { source: 5, target: 4, relationships: 5, occurrences: 9, kinds: { CALLS: 4, INJECTS: 1 }, inCycle: false },
  ],
  cycles: [{ members: [3, 4], path: [3, 4, 3] }],
  elapsedMicros: 120,
}

function backend() {
  const requests: URLSearchParams[] = []
  server.use(
    http.get('*/api/v1/auth/me', () => HttpResponse.json(testUser)),
    http.get('*/api/v1/projects/:id', () => HttpResponse.json(project())),
    http.get('*/api/v1/projects/:id/analyses', () => HttpResponse.json([snapshot()])),
    http.get('*/api/v1/snapshots/:id/dependencies', ({ request }) => {
      const query = new URL(request.url).searchParams
      requests.push(query)
      if (query.get('level') === 'TYPE') {
        return HttpResponse.json({
          ...packages,
          level: 'TYPE',
          units: [unit(41, 'Owner', { kind: 'CLASS' }), unit(42, 'Pet', { kind: 'CLASS' })],
          cells: [],
          cycles: [],
        })
      }
      return HttpResponse.json(packages)
    }),
    http.get('*/api/v1/snapshots/:id/dependencies/evidence', () =>
      HttpResponse.json({
        items: [
          {
            from: { id: 70, key: 'type:com.acme.service.AuditLog', kind: 'CLASS', name: 'AuditLog', qualifiedName: 'com.acme.service.AuditLog', parentId: 4, childCount: 2, test: false, location: null, role: 'SERVICE', layer: 'service' },
            to: { id: 71, key: 'type:com.acme.config.DomainService', kind: 'ANNOTATION', name: 'DomainService', qualifiedName: 'com.acme.config.DomainService', parentId: 3, childCount: 0, test: false, location: null, role: null, layer: null },
            kind: 'IMPORTS',
            resolution: 'RESOLVED',
            occurrences: 1,
            evidence: [{ path: 'src/main/java/com/acme/service/AuditLog.java', line: 3, origin: 'import' }],
          },
        ],
        total: 1,
        page: 0,
        size: 50,
      }),
    ),
  )
  return requests
}

describe('dependencies', () => {
  it('draws the matrix with short labels and marks cycle cells', async () => {
    backend()
    renderRoute(`/p/${PROJECT_ID}/dependencies`)
    const grid = await screen.findByRole('grid', { name: 'Dependency matrix' })
    expect(within(grid).getAllByRole('button')).toHaveLength(5) // only non-empty cells are rendered
    expect(within(grid).getByRole('button', { name: 'service depends on config: 2 relationships, part of a cycle' })).toBeInTheDocument()
    expect(within(grid).getByRole('button', { name: 'web depends on service: 5 relationships' })).toBeInTheDocument()
    expect(screen.getByText('6 packages · 5 dependencies · 1 cycle')).toBeInTheDocument()
  })

  it('lists cycles and opens the evidence behind a step', async () => {
    backend()
    renderRoute(`/p/${PROJECT_ID}/dependencies`)
    const user = userEvent.setup()
    const details = await screen.findByRole('complementary', { name: 'Dependency details' })
    expect(within(details).getByText('2 units depend on each other. Example cycle:')).toBeInTheDocument()

    await user.click(within(details).getByRole('button', { name: 'Show why service depends on config' }))
    expect(await within(details).findByText('service → config')).toBeInTheDocument()
    expect(within(details).getByText(/1 imports · 1 references/)).toHaveTextContent('1 imports · 1 references · part of a cycle')
    const relationship = await within(details).findByRole('list', { name: 'Relationships' })
    expect(within(relationship).getByRole('link', { name: 'AuditLog' })).toHaveAttribute('href', expect.stringContaining('node=70'))
    expect(within(relationship).getByText('AuditLog.java:3')).toBeInTheDocument()
  })

  it('sorts metrics by distance from the main sequence', async () => {
    backend()
    renderRoute(`/p/${PROJECT_ID}/dependencies`)
    const user = userEvent.setup()
    await user.click(await screen.findByRole('tab', { name: 'Metrics' }))
    const rows = within(screen.getByRole('table')).getAllByRole('row').slice(1)
    expect(rows[0]).toHaveTextContent('domain') // D = 1.00
    expect(rows.at(-2)).toHaveTextContent('web') // D = 0.00
    expect(rows.at(-1)).toHaveTextContent(/system.*–.*–/) // isolated: instability undefined
  })

  it('can show type-level dependencies of the whole project', async () => {
    const requests = backend()
    renderRoute(`/p/${PROJECT_ID}/dependencies?level=TYPE`)
    const user = userEvent.setup()
    await user.selectOptions(await screen.findByRole('combobox', { name: 'Package' }), 'all')
    await waitFor(() => expect(requests.some((r) => r.get('level') === 'TYPE' && !r.has('scope'))).toBe(true))
  })

  it('asks for a package before showing type-level dependencies', async () => {
    const requests = backend()
    const { router } = renderRoute(`/p/${PROJECT_ID}/dependencies`)
    const user = userEvent.setup()
    await user.click(await screen.findByRole('radio', { name: 'Types' }))
    expect(await screen.findByText('Choose a package (or all packages) to see the dependencies between types.')).toBeInTheDocument()
    expect(requests.every((r) => r.get('level') !== 'TYPE')).toBe(true)

    await user.selectOptions(screen.getByRole('combobox', { name: 'Package' }), '1')
    expect(router.state.location.search).toContain('scope=1')
    await waitFor(() => expect(requests.some((r) => r.get('level') === 'TYPE' && r.get('scope') === '1')).toBe(true))
    expect(await screen.findByText('2 types · 0 dependencies · 0 cycles')).toBeInTheDocument()
  })
})

describe('dependency labels', () => {
  it('strips the common package prefix', () => {
    const { labels, prefix } = shortLabels([unit(1, 'com.acme.web'), unit(2, 'com.acme.web.api'), unit(3, 'com.acme.domain')])
    expect(prefix).toBe('com.acme')
    expect([...labels.values()]).toEqual(['web', 'web.api', 'domain'])
  })

  it('shades cells logarithmically', () => {
    expect(cellIntensity(0, 10)).toBe(0)
    expect(cellIntensity(10, 10)).toBeCloseTo(0.9)
    expect(cellIntensity(1, 1000)).toBeLessThan(0.3)
  })
})
