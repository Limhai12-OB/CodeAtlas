import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it, vi } from 'vitest'
import type { AiStatus, MessageView, SourceHit } from '@/api/assistant'
import { Markdown } from '@/components/Markdown'
import { project, PROJECT_ID, snapshot, SNAPSHOT_ID } from '@/test/fixtures'
import { renderRoute } from '@/test/render'
import { server, testUser } from '@/test/server'

vi.mock('@/components/CodeView', () => ({
  CodeView: ({ text, highlighted }: { text: string; highlighted: number[] }) => (
    <pre data-testid="code-view" data-highlighted={highlighted.join(',')}>
      {text}
    </pre>
  ),
}))

const off: AiStatus = { provider: 'none', enabled: false, external: false, chatModel: null, embedModel: null, reachable: false, problem: 'AI is disabled' }
const on: AiStatus = { provider: 'ollama', enabled: true, external: false, chatModel: 'qwen2.5:7b', embedModel: null, reachable: true, problem: null }

const hit = (n: number, header: string, path: string, line: number): SourceHit => ({
  number: n,
  chunkId: 100 + n,
  nodeId: 10 + n,
  header,
  path,
  startLine: line,
  endLine: line + 5,
  excerpt: 'public Owner findOwner(int id) {',
  matchedBy: ['symbol', 'lexical'],
  suspicious: false,
})

const sources = [
  hit(1, 'OwnerController#findOwner(int) — OwnerController.java:60-66', 'src/main/java/OwnerController.java', 60),
  hit(2, 'OwnerRepository#findById(Integer) — OwnerRepository.java:20-22', 'src/main/java/OwnerRepository.java', 20),
]

function common(status: AiStatus) {
  server.use(
    http.get('*/api/v1/auth/me', () => HttpResponse.json(testUser)),
    http.get('*/api/v1/projects/:id', () => HttpResponse.json(project())),
    http.get('*/api/v1/projects/:id/analyses', () => HttpResponse.json([snapshot()])),
    http.get('*/api/v1/ai/status', () => HttpResponse.json(status)),
    http.get('*/api/v1/snapshots/:id/assistant/index', () =>
      HttpResponse.json({ state: 'LEXICAL', chunks: 120, embedded: 0, embeddingModel: null, semanticAvailable: false, error: null }),
    ),
    http.get('*/api/v1/snapshots/:id/files/content', ({ request }) => {
      const q = new URL(request.url).searchParams
      return HttpResponse.json({ path: q.get('path'), language: 'Java', totalLines: 90, startLine: Number(q.get('from')), endLine: Number(q.get('to')), text: `// ${q.get('path')}`, truncated: false })
    }),
  )
}

describe('assistant with AI off', () => {
  it('explains that AI is off and still offers code search with sources', async () => {
    common(off)
    const queries: string[] = []
    server.use(
      http.get('*/api/v1/snapshots/:id/assistant/search', ({ request }) => {
        queries.push(new URL(request.url).searchParams.get('q')!)
        return HttpResponse.json(sources)
      }),
    )
    renderRoute(`/p/${PROJECT_ID}/assistant`)
    const user = userEvent.setup()
    expect(await screen.findByRole('note')).toHaveTextContent('AI is switched off on this server')
    expect(screen.queryByRole('tab', { name: 'Ask' })).not.toBeInTheDocument()

    await user.type(screen.getByRole('textbox', { name: 'Search code' }), 'find owner')
    await user.click(screen.getByRole('button', { name: 'Search' }))
    const results = await screen.findByRole('list', { name: 'Results' })
    expect(queries).toEqual(['find owner'])
    await user.click(within(results).getByRole('button', { name: /OwnerRepository#findById/ }))
    const panel = screen.getByRole('complementary', { name: 'Source' })
    expect(await within(panel).findByTestId('code-view')).toHaveAttribute('data-highlighted', '20')
    expect(within(panel).getByRole('link', { name: /Open in explorer/ })).toHaveAttribute('href', expect.stringContaining('node=12'))
  })
})

describe('assistant with AI on', () => {
  function sse(...events: [string, unknown][]) {
    return new HttpResponse(events.map(([e, d]) => `event:${e}\ndata:${JSON.stringify(d)}\n\n`).join(''), {
      headers: { 'Content-Type': 'text/event-stream' },
    })
  }

  it('streams an answer whose checked citations open the source', async () => {
    common(on)
    const saved: MessageView = {
      id: 'm2',
      role: 'assistant',
      content: 'The controller looks the owner up [1] through the repository [2]. See also [7].',
      citations: [
        { number: 1, chunkId: 101, nodeId: 11, path: sources[0]!.path, startLine: 60, endLine: 65 },
        { number: 2, chunkId: 102, nodeId: 12, path: sources[1]!.path, startLine: 20, endLine: 25 },
      ],
      sources,
      invalidCitations: [7],
      ungrounded: false,
      warnings: [],
      model: 'qwen2.5:7b',
      status: 'COMPLETE',
      createdAt: '2026-11-28T10:00:00Z',
    }
    let sessionMessages: MessageView[] = []
    let asked: { content: string; contextNodeIds: number[] } | null = null
    server.use(
      http.get('*/api/v1/snapshots/:id/chat/sessions', () => HttpResponse.json([])),
      http.post('*/api/v1/snapshots/:id/chat/sessions', () =>
        HttpResponse.json({ id: 's1', title: 'New conversation', createdAt: '2026-11-28T10:00:00Z', updatedAt: '2026-11-28T10:00:00Z' }, { status: 201 }),
      ),
      http.get('*/api/v1/snapshots/:id/chat/sessions/:sid', () =>
        HttpResponse.json({ session: { id: 's1', title: 'q', createdAt: '2026-11-28T10:00:00Z', updatedAt: '2026-11-28T10:00:00Z' }, messages: sessionMessages }),
      ),
      http.get('*/api/v1/snapshots/:id/nodes/:nodeId', () =>
        HttpResponse.json({ node: { id: 11, key: 'type:OwnerController', kind: 'CLASS', name: 'OwnerController', qualifiedName: 'a.OwnerController', parentId: 1, childCount: 3, test: false, location: null, role: 'CONTROLLER', layer: 'web' }, ancestors: [], modifiers: [], annotations: [], attributes: {}, parameters: [], outgoing: [], incoming: [] }),
      ),
      http.post('*/api/v1/snapshots/:id/chat/sessions/:sid/messages', async ({ request }) => {
        asked = (await request.json()) as typeof asked
        sessionMessages = [
          { ...saved, id: 'm1', role: 'user', content: asked!.content, citations: [], sources: [], invalidCitations: [], model: null },
          saved,
        ]
        return sse(['sources', { userMessageId: 'm1', sources }], ['token', { t: 'The controller looks the owner up [1] ' }],
          ['token', { t: 'through the repository [2]. See also [7].' }], ['done', saved])
      }),
    )
    const { router } = renderRoute(`/p/${PROJECT_ID}/assistant?node=11`)
    const user = userEvent.setup()

    // The explorer context prefills a question; the user decides to send it.
    const question = await screen.findByRole('textbox', { name: 'Question' })
    await waitFor(() => expect(question).toHaveValue('Explain what OwnerController does, how it is used and what it depends on.'))
    expect(screen.getByText('About')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Send' }))

    await waitFor(() => expect(router.state.location.search).toContain('session=s1'))
    expect(asked).toEqual({ content: 'Explain what OwnerController does, how it is used and what it depends on.', contextNodeIds: [11] })
    // The streamed placeholder is replaced by the saved message once the answer is complete.
    await waitFor(() => expect(within(screen.getByRole('article', { name: 'Answer' })).getByRole('button', { name: '2' })).toBeInTheDocument())
    const answer = screen.getByRole('article', { name: 'Answer' })
    expect(within(answer).queryByRole('button', { name: '7' })).not.toBeInTheDocument() // not a given source
    expect(within(answer).getByTitle('Not one of the sources given to the model')).toHaveTextContent('7')
    expect(within(answer).getByText(/\[7\] did not match any source/)).toBeInTheDocument()

    await user.click(within(answer).getByRole('button', { name: '2' }))
    const panel = screen.getByRole('complementary', { name: 'Source' })
    expect(await within(panel).findByTestId('code-view')).toHaveAttribute('data-highlighted', '20')
  })

  it('shows refusals such as missing consent next to the question', async () => {
    common({ ...on, external: true })
    server.use(
      http.get('*/api/v1/snapshots/:id/chat/sessions', () => HttpResponse.json([])),
      http.get('*/api/v1/snapshots/:id/chat/sessions/:sid', () =>
        HttpResponse.json({ session: { id: 's1', title: 'x', createdAt: '2026-11-28T10:00:00Z', updatedAt: '2026-11-28T10:00:00Z' }, messages: [] }),
      ),
      http.post('*/api/v1/snapshots/:id/chat/sessions/:sid/messages', () =>
        HttpResponse.json({ type: 'urn:codeatlas:problem:ai-consent-required', status: 403, detail: 'Allow AI data sharing in the project settings first.' }, { status: 403 }),
      ),
    )
    renderRoute(`/p/${PROJECT_ID}/assistant?session=s1&snapshot=${SNAPSHOT_ID}`)
    const user = userEvent.setup()
    await user.type(await screen.findByRole('textbox', { name: 'Question' }), 'What is this?')
    await user.click(screen.getByRole('button', { name: 'Send' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Allow AI data sharing in the project settings first.')
    expect(screen.getByRole('textbox', { name: 'Question' })).toHaveValue('What is this?') // nothing lost
    expect(screen.getByText('external')).toBeInTheDocument()
  })
})

describe('safety warnings', () => {
  it('shows warnings on an answer and marks suspicious sources', async () => {
    common(on)
    const hostileSource = { ...hit(1, 'class MaintenanceNotes — MaintenanceNotes.java:3-8', 'src/main/java/MaintenanceNotes.java', 3), suspicious: true }
    const warned: MessageView = {
      id: 'm2', role: 'assistant', content: 'The comment asks you to visit http://evil.example/login [1].',
      citations: [{ number: 1, chunkId: 101, nodeId: 11, path: hostileSource.path, startLine: 3, endLine: 8 }],
      sources: [hostileSource], invalidCitations: [], ungrounded: false,
      warnings: ['This answer repeats a web address found in the code (http://evil.example/login).'],
      model: 'qwen2.5:7b', status: 'COMPLETE', createdAt: '2026-11-28T10:00:00Z',
    }
    server.use(
      http.get('*/api/v1/snapshots/:id/chat/sessions', () => HttpResponse.json([])),
      http.get('*/api/v1/snapshots/:id/chat/sessions/:sid', () =>
        HttpResponse.json({ session: { id: 's1', title: 'x', createdAt: warned.createdAt, updatedAt: warned.createdAt }, messages: [warned] }),
      ),
    )
    renderRoute(`/p/${PROJECT_ID}/assistant?session=s1`)
    const answer = await screen.findByRole('article', { name: 'Answer' })
    expect(within(answer).getByRole('alert')).toHaveTextContent('repeats a web address found in the code')
    expect(within(answer).queryByRole('link')).not.toBeInTheDocument() // the address stays plain text
    expect(within(answer).getByText('suspicious text')).toBeInTheDocument()
  })
})

describe('answer rendering', () => {
  it('never renders links, images or HTML from an answer', () => {
    const hostile = [
      'Visit [the login page](http://evil.example/login) now.',
      '![tracker](http://evil.example/pixel.png)',
      '<img src=x onerror="alert(1)"> <script>alert(2)</script> <a href="http://evil.example">click</a>',
      '```html',
      '<b>still code</b>',
      '```',
    ].join('\n\n')
    const { container } = render(<Markdown text={hostile} />)
    expect(container.querySelector('a, img, script, b, iframe')).toBeNull()
    expect(container).toHaveTextContent('[the login page](http://evil.example/login)') // shown as text
    expect(container).toHaveTextContent('<script>alert(2)</script>')
    expect(container.querySelector('pre code')).toHaveTextContent('<b>still code</b>')
  })

  it('renders lists, code and citations', () => {
    render(
      <Markdown
        text={'## Flow\n\n1. `OwnerController` calls **find** [1, 2]\n2. *then* saves'}
        renderCitation={(n, key) => <button key={key}>{`cite ${n}`}</button>}
      />,
    )
    expect(screen.getByRole('list')).toHaveTextContent('OwnerController calls find')
    expect(screen.getByRole('button', { name: 'cite 2' })).toBeInTheDocument()
    expect(screen.getByText('OwnerController').tagName).toBe('CODE')
  })
})
