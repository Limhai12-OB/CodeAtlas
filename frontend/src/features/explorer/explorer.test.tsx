import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import type { GraphView, NodeDetail, ViewNode, ViewRequest } from '@/api/graph'
import { installFlowShims } from '@/test/flow'
import { project, PROJECT_ID, snapshot, SNAPSHOT_ID } from '@/test/fixtures'
import { renderRoute } from '@/test/render'
import { server, testUser } from '@/test/server'
import { useExplorerStore } from './state'

// CodeMirror needs text measurement APIs jsdom lacks; the explorer's behaviour is what is tested here.
vi.mock('@/components/CodeView', () => ({
  CodeView: ({ text, firstLine, highlighted }: { text: string; firstLine: number; highlighted: number[] }) => (
    <pre data-testid="code-view" data-first-line={firstLine} data-highlighted={highlighted.join(',')}>
      {text}
    </pre>
  ),
}))

// module 1 > packages 2 (com.acme.shop.web) and 3 (com.acme.shop.domain); 2 > A (4), 3 > B (5); A has member run (6)
const N = {
  module: { id: 1, key: 'module:.', kind: 'MODULE', name: 'shop', qualifiedName: 'shop', parentId: null, childCount: 2, role: null, layer: null },
  web: { id: 2, key: 'package:web', kind: 'PACKAGE', name: 'com.acme.shop.web', qualifiedName: 'com.acme.shop.web', parentId: 1, childCount: 1, role: null, layer: null },
  domain: { id: 3, key: 'package:domain', kind: 'PACKAGE', name: 'com.acme.shop.domain', qualifiedName: 'com.acme.shop.domain', parentId: 1, childCount: 1, role: null, layer: null },
  a: { id: 4, key: 'type:com.acme.shop.web.A', kind: 'CLASS', name: 'A', qualifiedName: 'com.acme.shop.web.A', parentId: 2, childCount: 1, role: 'CONTROLLER', layer: 'web' },
  b: { id: 5, key: 'type:com.acme.shop.domain.Bee', kind: 'CLASS', name: 'Bee', qualifiedName: 'com.acme.shop.domain.Bee', parentId: 3, childCount: 0, role: 'ENTITY', layer: 'domain' },
}

function viewFor(request: ViewRequest, overrides: Partial<GraphView> = {}): GraphView {
  const expanded = new Set(request.expanded ?? [])
  const nodes: ViewNode[] = [{ ...N.module, expanded: expanded.has(1), test: false }]
  if (expanded.has(1)) {
    nodes.push({ ...N.web, expanded: expanded.has(2), test: false }, { ...N.domain, expanded: expanded.has(3), test: false })
    if (expanded.has(2)) nodes.push({ ...N.a, expanded: false, test: false })
    if (expanded.has(3)) nodes.push({ ...N.b, expanded: false, test: false })
  }
  const ids = new Set(nodes.map((n) => n.id))
  const src = ids.has(4) ? 4 : 2
  const dst = ids.has(5) ? 5 : 3
  const edges = ids.has(src) && ids.has(dst) && expanded.has(1)
    ? [{ source: src, target: dst, relationships: 3, occurrences: 4, kinds: { CALLS: 3 }, resolved: 3, inferred: 0, external: 0 }]
    : []
  return { nodes, edges, truncated: false, candidates: nodes.length, edgesTruncated: false, edgeCandidates: edges.length, elapsedMicros: 50, ...overrides }
}

const detailOfA: NodeDetail = {
  node: {
    id: 4,
    key: N.a.key,
    kind: 'CLASS',
    name: 'A',
    qualifiedName: N.a.qualifiedName,
    parentId: 2,
    childCount: 1,
    test: false,
    location: { path: 'src/main/java/com/acme/shop/web/A.java', startLine: 5, endLine: 20 },
    role: 'CONTROLLER',
    layer: 'web',
  },
  ancestors: [
    { id: 1, key: 'module:.', kind: 'MODULE', name: 'shop' },
    { id: 2, key: 'package:web', kind: 'PACKAGE', name: 'com.acme.shop.web' },
  ],
  modifiers: ['public'],
  annotations: [{ name: 'RestController', qualifiedName: 'org.springframework.web.bind.annotation.RestController', attributes: {} }],
  attributes: { test: 'false', javadoc: 'Entry point for {@link Bee} orders.', role: 'CONTROLLER', layer: 'web' },
  parameters: [],
  outgoing: [{ kind: 'CALLS', count: 3 }],
  incoming: [],
}

const detailOfBee: NodeDetail = {
  ...detailOfA,
  node: { ...detailOfA.node, id: 5, key: N.b.key, name: 'Bee', qualifiedName: N.b.qualifiedName, parentId: 3, childCount: 0 },
  ancestors: [
    { id: 1, key: 'module:.', kind: 'MODULE', name: 'shop' },
    { id: 3, key: 'package:domain', kind: 'PACKAGE', name: 'com.acme.shop.domain' },
  ],
  annotations: [],
  attributes: { test: 'false' },
  outgoing: [],
  incoming: [{ kind: 'CALLS', count: 3 }],
}

const evidenceRequests: string[] = []

function backend(overrides: Partial<GraphView> = {}) {
  const requests: ViewRequest[] = []
  server.use(
    http.get('*/api/v1/auth/me', () => HttpResponse.json(testUser)),
    http.get('*/api/v1/projects/:id', () => HttpResponse.json(project())),
    http.get('*/api/v1/projects/:id/analyses', () => HttpResponse.json([snapshot()])),
    http.post('*/api/v1/snapshots/:id/graph/view', async ({ request }) => {
      const body = (await request.json()) as ViewRequest
      requests.push(body)
      return HttpResponse.json(viewFor(body, overrides))
    }),
    http.get('*/api/v1/snapshots/:id/nodes/:nodeId', ({ params }) =>
      HttpResponse.json(params.nodeId === '5' ? detailOfBee : detailOfA),
    ),
    http.get('*/api/v1/snapshots/:id/nodes/:nodeId/relations', () =>
      HttpResponse.json({
        items: [
          {
            node: { ...detailOfBee.node },
            kind: 'CALLS',
            resolution: 'RESOLVED',
            occurrences: 2,
            evidence: [{ path: 'src/main/java/com/acme/shop/web/A.java', line: 12, origin: 'method-call' }],
            attributes: {},
            via: { id: 6, key: 'method:A#run()', kind: 'METHOD', name: 'run' },
          },
        ],
        total: 1,
        page: 0,
        size: 50,
      }),
    ),
    http.get('*/api/v1/snapshots/:id/files/content', ({ request }) => {
      const url = new URL(request.url)
      return HttpResponse.json({
        path: url.searchParams.get('path'),
        language: 'Java',
        totalLines: 40,
        startLine: Number(url.searchParams.get('from')),
        endLine: Number(url.searchParams.get('to')),
        text: 'bee.order();',
        truncated: false,
      })
    }),
    http.get('*/api/v1/snapshots/:id/search', () => HttpResponse.json([detailOfBee.node])),
    http.get('*/api/v1/snapshots/:id/dependencies/evidence', ({ request }) => {
      const q = new URL(request.url).searchParams
      evidenceRequests.push(`${q.get('source')}->${q.get('target')}`)
      return HttpResponse.json({
        items: [
          {
            from: { ...detailOfA.node, id: 6, key: 'method:A#run()', kind: 'METHOD', name: 'run' },
            to: detailOfBee.node,
            kind: 'CALLS',
            resolution: 'RESOLVED',
            occurrences: 2,
            evidence: [{ path: 'src/main/java/com/acme/shop/web/A.java', line: 12, origin: 'method-call' }],
          },
          {
            from: detailOfA.node,
            to: detailOfBee.node,
            kind: 'IMPORTS', // hidden on the canvas, so not listed
            resolution: 'RESOLVED',
            occurrences: 1,
            evidence: [{ path: 'src/main/java/com/acme/shop/web/A.java', line: 3, origin: 'import' }],
          },
        ],
        total: 2,
        page: 0,
        size: 50,
      })
    }),
  )
  return requests
}

describe('architecture explorer', () => {
  beforeAll(() => installFlowShims())
  beforeEach(() => useExplorerStore.setState({ snapshotId: null, expanded: [], initialized: false }))

  it('opens the modules on first visit and shows packages by their distinguishing name', async () => {
    const requests = backend()
    renderRoute(`/p/${PROJECT_ID}/explorer`)

    expect(await screen.findByText('web')).toBeInTheDocument()
    expect(screen.getByText('domain')).toBeInTheDocument()
    expect(requests[0]!.expanded).toEqual([])
    await waitFor(() => expect(requests.some((r) => r.expanded?.includes(1))).toBe(true))
    expect(requests.at(-1)!.edgeKinds).toEqual(['ASSOCIATES', 'CALLS', 'EXTENDS', 'IMPLEMENTS', 'INJECTS', 'REFERENCES']) // imports start hidden
    expect(await screen.findByText(/3 nodes · 1 links/)).toBeInTheDocument()
  })

  it('expands a package, selects it and remembers the expansion', async () => {
    const requests = backend()
    const { router } = renderRoute(`/p/${PROJECT_ID}/explorer`)
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Expand com.acme.shop.web' }))

    await waitFor(() => expect(requests.some((r) => r.expanded?.includes(2))).toBe(true))
    expect(await screen.findByText('A')).toBeInTheDocument()
    expect(router.state.location.search).toContain('node=2')
    expect(JSON.parse(localStorage.getItem(`codeatlas.explorer.${SNAPSHOT_ID}`)!).expanded).toContain(2)
  })

  it('inspects a type: details, relationships with evidence, and the source at that line', async () => {
    backend()
    useExplorerStore.setState({ snapshotId: SNAPSHOT_ID, expanded: [1, 2], initialized: true })
    renderRoute(`/p/${PROJECT_ID}/explorer?node=4`)
    const user = userEvent.setup()

    const inspector = await screen.findByRole('complementary', { name: 'Inspector' })
    expect(await within(inspector).findByRole('heading', { name: 'A' })).toBeInTheDocument()
    expect(within(inspector).getByText('Entry point for Bee orders.')).toBeInTheDocument() // javadoc tags rendered plain
    expect(within(inspector).getByText('@RestController')).toBeInTheDocument()
    expect(within(inspector).getByRole('navigation', { name: 'Breadcrumb' })).toHaveTextContent('com.acme.shop.web')

    await user.click(within(inspector).getByRole('tab', { name: 'Relationships' }))
    expect(await within(inspector).findByText('via run()')).toBeInTheDocument()
    await user.click(within(inspector).getByRole('button', { name: 'A.java:12' }))

    const code = await within(inspector).findByTestId('code-view')
    expect(code).toHaveTextContent('bee.order();')
    expect(code).toHaveAttribute('data-highlighted', '12')
    expect(Number(code.getAttribute('data-first-line'))).toBeLessThanOrEqual(12)
  })

  it('reveals a symbol picked in ⌘K search by expanding its ancestors', async () => {
    const requests = backend()
    const { router } = renderRoute(`/p/${PROJECT_ID}/explorer`)
    const user = userEvent.setup()
    await screen.findByText('web')

    await user.keyboard('{Meta>}k{/Meta}')
    await user.type(await screen.findByPlaceholderText(/Find a class/), 'Bee')
    await user.click(await screen.findByRole('option', { name: /Bee/ }))

    await waitFor(() => expect(router.state.location.search).toContain('node=5'))
    await waitFor(() => expect(requests.some((r) => r.expanded?.includes(3))).toBe(true))
    expect(await screen.findByRole('heading', { name: 'Bee' })).toBeInTheDocument()
  })

  it('changes the projection when filters change', async () => {
    const requests = backend()
    const { router } = renderRoute(`/p/${PROJECT_ID}/explorer`)
    const user = userEvent.setup()
    await screen.findByText('web')

    await user.click(screen.getByRole('button', { name: /Filters/ }))
    await user.click(await screen.findByRole('checkbox', { name: 'Imports' }))
    await user.click(screen.getByRole('checkbox', { name: 'Test code' }))

    await waitFor(() => expect(requests.some((r) => r.edgeKinds?.includes('IMPORTS') && r.includeTests)).toBe(true))
    expect(router.state.location.search).toContain('tests=1')
  })

  it('opens a relationship line: what it is made of and the code behind it', async () => {
    backend()
    useExplorerStore.setState({ snapshotId: SNAPSHOT_ID, expanded: [1, 2, 3], initialized: true })
    const { router } = renderRoute(`/p/${PROJECT_ID}/explorer`)
    const user = userEvent.setup()

    // The count on a line is a button: A → Bee carries 3 calls.
    await user.click(await screen.findByRole('button', { name: '3 relationships: 3 calls. Show details' }))
    expect(router.state.location.search).toContain('edge=4_5')
    expect(router.state.location.search).not.toContain('node=')
    // The selected line is redrawn bright above the dimmed line layer.
    await waitFor(() => expect(document.querySelector('[data-testid=focus-line]')).toHaveAttribute('data-role', 'focus'))

    const inspector = screen.getByRole('complementary', { name: 'Inspector' })
    expect(within(inspector).getByText('Relationship')).toBeInTheDocument()
    expect(within(inspector).getByText(/depends on/)).toHaveTextContent('A depends on Bee: 3 calls.')
    const list = await within(inspector).findByRole('list', { name: 'Relationships behind this line' })
    expect(evidenceRequests).toContain('4->5')
    expect(within(list).getAllByRole('listitem')).toHaveLength(1) // the import is filtered out with its kind

    await user.click(within(list).getByRole('button', { name: 'A.java:12' }))
    expect(await within(list).findByTestId('code-view')).toHaveAttribute('data-highlighted', '12')

    // Selecting an end of the line switches back to the box.
    await user.click(within(inspector).getByRole('button', { name: 'Select A' }))
    expect(router.state.location.search).toContain('node=4')
    expect(router.state.location.search).not.toContain('edge=')
  })

  it('shows how to move around once, until dismissed', async () => {
    backend()
    localStorage.removeItem('codeatlas.explorer.hint.dismissed')
    const first = renderRoute(`/p/${PROJECT_ID}/explorer`)
    const user = userEvent.setup()
    expect(await screen.findByText(/Scroll to move/)).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Hide navigation hint' }))
    expect(screen.queryByText(/Scroll to move/)).not.toBeInTheDocument()
    first.unmount()
    renderRoute(`/p/${PROJECT_ID}/explorer`)
    expect(await screen.findByText('inferred')).toBeInTheDocument() // the legend stays
    expect(screen.queryByText(/Scroll to move/)).not.toBeInTheDocument()
  })

  it('warns when the view is larger than the server returns', async () => {
    backend({ truncated: true, candidates: 912 })
    renderRoute(`/p/${PROJECT_ID}/explorer`)
    expect(await screen.findByText(/of 912 nodes/)).toBeInTheDocument()
  })

  it('points to the history when no analysis has completed yet', async () => {
    backend()
    server.use(http.get('*/api/v1/projects/:id/analyses', () => HttpResponse.json([snapshot({ status: 'RUNNING' })])))
    renderRoute(`/p/${PROJECT_ID}/explorer`)
    expect(await screen.findByText('No completed analysis yet')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Go to Analysis History' })).toBeInTheDocument()
  })
})
