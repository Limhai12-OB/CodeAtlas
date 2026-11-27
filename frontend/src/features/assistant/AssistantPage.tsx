import { AlertTriangle, Bot, ExternalLink, Loader2, MessageSquarePlus, Search, Send, Sparkles, Square, Trash2, X } from 'lucide-react'
import { useEffect, useMemo, useRef, useState, type FormEvent, type KeyboardEvent } from 'react'
import { Link, useParams, useSearchParams } from 'react-router'
import { useQueryClient } from '@tanstack/react-query'
import type { SnapshotView } from '@/api/analyses'
import {
  createSession,
  deleteSession,
  streamAnswer,
  useAiStatus,
  useBuildIndex,
  useCodeSearch,
  useIndexStatus,
  useSession,
  useSessions,
  type AiStatus,
  type MessageView,
  type SourceHit,
} from '@/api/assistant'
import { useNodeDetail } from '@/api/graph'
import { Markdown } from '@/components/Markdown'
import { SnapshotGate } from '@/components/SnapshotGate'
import { SourcePreview } from '@/components/SourcePreview'
import { ErrorState, Spinner } from '@/components/StatusViews'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Textarea } from '@/components/ui/textarea'
import { cn } from '@/lib/utils'

/** AI Assistant: grounded answers with checked citations, plus code search that works without AI. */
export function AssistantPage() {
  return (
    <SnapshotGate icon={Bot} emptyText="The assistant answers from the source code of a completed analysis.">
      {(snapshot) => <Assistant key={snapshot.id} snapshot={snapshot} />}
    </SnapshotGate>
  )
}

function Assistant({ snapshot }: { snapshot: SnapshotView }) {
  const status = useAiStatus()
  const [search, setSearch] = useSearchParams()
  const tab = search.get('tab') === 'search' || status.data?.enabled === false ? 'search' : 'ask'
  const contextNode = Number(search.get('node')) || null
  const [source, setSource] = useState<SourceHit | null>(null)
  const set = (patch: Record<string, string | null>) =>
    setSearch((prev) => {
      const next = new URLSearchParams(prev)
      for (const [k, v] of Object.entries(patch)) {
        if (v === null) next.delete(k)
        else next.set(k, v)
      }
      return next
    })

  if (status.isPending) {
    return (
      <div className="grid h-full place-items-center">
        <Spinner />
      </div>
    )
  }
  if (status.isError) return <ErrorState message={status.error.message} onRetry={() => status.refetch()} />

  return (
    <div className="flex h-full min-h-0 flex-col">
      <header className="flex flex-wrap items-center gap-3 border-b px-4 py-2">
        {status.data.enabled && (
          <div role="tablist" aria-label="Assistant mode" className="inline-flex rounded-md border p-0.5 text-[12.5px]">
            {(['ask', 'search'] as const).map((t) => (
              <button
                key={t}
                type="button"
                role="tab"
                aria-selected={tab === t}
                onClick={() => set({ tab: t === 'ask' ? null : 'search' })}
                className={cn('rounded px-2.5 py-0.5', tab === t ? 'bg-accent text-foreground' : 'text-muted-foreground hover:text-foreground')}
              >
                {t === 'ask' ? 'Ask' : 'Search code'}
              </button>
            ))}
          </div>
        )}
        <ProviderBadge status={status.data} />
        <IndexBadge snapshotId={snapshot.id} />
      </header>
      {!status.data.enabled && (
        <p role="note" className="flex items-start gap-2 border-b bg-muted/30 px-4 py-2 text-[13px]">
          <Bot className="mt-0.5 size-4 shrink-0 text-muted-foreground" aria-hidden="true" />
          <span>
            AI is switched off on this server, so the assistant cannot write answers. Code search below works without AI: it
            finds the methods, classes and config files an answer would be based on. To enable answers, the server operator sets{' '}
            <code className="font-mono text-xs">CODEATLAS_AI_PROVIDER=ollama</code> (local models; no code leaves the server).
          </span>
        </p>
      )}
      {status.data.enabled && !status.data.reachable && status.data.problem && (
        <p role="alert" className="flex items-center gap-2 border-b border-amber-500/30 bg-amber-500/5 px-4 py-2 text-[13px]">
          <AlertTriangle className="size-4 shrink-0 text-amber-500" aria-hidden="true" />
          {status.data.problem}
        </p>
      )}
      <div className="flex min-h-0 flex-1">
        {tab === 'ask' ? (
          <Chat
            snapshotId={snapshot.id}
            contextNode={contextNode}
            onClearContext={() => set({ node: null })}
            sessionId={search.get('session')}
            onSession={(id) => set({ session: id })}
            onSource={setSource}
          />
        ) : (
          <CodeSearch snapshotId={snapshot.id} contextNode={contextNode} onSource={setSource} />
        )}
        {source && <SourcePanel snapshotId={snapshot.id} source={source} onClose={() => setSource(null)} />}
      </div>
    </div>
  )
}

function ProviderBadge({ status }: { status: AiStatus }) {
  if (!status.enabled) return <span className="text-xs text-muted-foreground">AI off</span>
  return (
    <span className="inline-flex items-center gap-1.5 text-xs text-muted-foreground" title={status.problem ?? undefined}>
      <span className={cn('size-1.5 rounded-full', status.reachable ? 'bg-emerald-500' : 'bg-amber-500')} aria-hidden="true" />
      {status.provider} · {status.chatModel}
      {status.external && <span className="rounded border px-1 text-[10px]">external</span>}
    </span>
  )
}

function IndexBadge({ snapshotId }: { snapshotId: string }) {
  const index = useIndexStatus(snapshotId)
  const build = useBuildIndex(snapshotId)
  const data = index.data
  if (!data) return null
  const label =
    data.state === 'NONE'
      ? 'Search index is built on first use'
      : data.state === 'LEXICAL'
        ? `Keyword search · ${data.chunks} excerpts`
        : data.state === 'EMBEDDING'
          ? `Building semantic index ${data.embedded} / ${data.chunks}`
          : data.state === 'READY'
            ? `Semantic search · ${data.embeddingModel}`
            : `Semantic index failed: ${data.error ?? ''}`
  return (
    <span className="ml-auto inline-flex items-center gap-2 text-xs text-muted-foreground">
      {data.state === 'EMBEDDING' && <Loader2 className="size-3 animate-spin" aria-hidden="true" />}
      <span>{label}</span>
      {data.semanticAvailable && (data.state === 'LEXICAL' || data.state === 'FAILED') && (
        <Button size="sm" variant="outline" className="h-6 px-2 text-[11px]" onClick={() => build.mutate()} disabled={build.isPending}>
          <Sparkles className="size-3" aria-hidden="true" /> Build semantic index
        </Button>
      )}
      {build.isError && <span className="text-destructive">{build.error.message}</span>}
    </span>
  )
}

// ------------------------------------------------------------------ chat

interface Pending {
  question: string
  sources: SourceHit[]
  text: string
  error: string | null
}

function Chat({
  snapshotId,
  contextNode,
  onClearContext,
  sessionId,
  onSession,
  onSource,
}: {
  snapshotId: string
  contextNode: number | null
  onClearContext: () => void
  sessionId: string | null
  onSession: (id: string | null) => void
  onSource: (s: SourceHit) => void
}) {
  const client = useQueryClient()
  const sessions = useSessions(snapshotId)
  const session = useSession(snapshotId, sessionId)
  const context = useNodeDetail(snapshotId, contextNode)
  const [draft, setDraft] = useState('')
  const [pending, setPending] = useState<Pending | null>(null)
  const [failure, setFailure] = useState<string | null>(null)
  const abort = useRef<AbortController | null>(null)
  const end = useRef<HTMLDivElement>(null)
  const prefilled = useRef<number | null>(null)

  // "Ask the assistant" from the explorer prefills a question about the node (the user still decides to send it).
  useEffect(() => {
    if (context.data && prefilled.current !== contextNode && !draft) {
      prefilled.current = contextNode
      setDraft(`Explain what ${context.data.node.name} does, how it is used and what it depends on.`)
    }
  }, [context.data, contextNode, draft])

  useEffect(() => {
    end.current?.scrollIntoView?.({ block: 'end' })
  }, [session.data, pending?.text])

  const streaming = pending !== null && pending.error === null

  async function send(e?: FormEvent) {
    e?.preventDefault()
    const question = draft.trim()
    if (!question || streaming) return
    setFailure(null)
    let id = sessionId
    try {
      if (!id) {
        id = (await createSession(snapshotId)).id
        onSession(id)
      }
    } catch (err) {
      setFailure((err as Error).message)
      return
    }
    setDraft('')
    setPending({ question, sources: [], text: '', error: null })
    const controller = new AbortController()
    abort.current = controller
    const sid = id
    try {
      await streamAnswer(
        snapshotId,
        sid,
        question,
        contextNode ? [contextNode] : [],
        {
          onSources: (sources) => setPending((p) => (p ? { ...p, sources } : p)),
          onToken: (t) => setPending((p) => (p ? { ...p, text: p.text + t } : p)),
          onDone: () => setPending(null),
          onError: (message) => setPending((p) => (p ? { ...p, error: message } : p)),
        },
        controller.signal,
      )
    } catch (err) {
      if ((err as Error).name === 'AbortError') {
        setPending(null)
      } else {
        setPending(null)
        setDraft(question)
        setFailure((err as Error).message)
      }
    } finally {
      abort.current = null
      await client.invalidateQueries({ queryKey: ['assistant', snapshotId, 'session', sid] })
      await client.invalidateQueries({ queryKey: ['assistant', snapshotId, 'sessions'] })
      setPending((p) => (p && p.error === null ? null : p))
    }
  }

  function keyDown(e: KeyboardEvent<HTMLTextAreaElement>) {
    if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) {
      e.preventDefault()
      void send()
    }
  }

  const messages = session.data?.messages ?? []

  return (
    <>
      <nav aria-label="Conversations" className="flex w-60 shrink-0 flex-col border-r">
        <div className="p-2">
          <Button variant="outline" size="sm" className="w-full justify-start" onClick={() => onSession(null)}>
            <MessageSquarePlus className="size-3.5" aria-hidden="true" /> New conversation
          </Button>
        </div>
        <ul className="min-h-0 flex-1 overflow-y-auto pb-2">
          {sessions.data?.map((s) => (
            <li key={s.id} className="group relative">
              <button
                type="button"
                onClick={() => onSession(s.id)}
                aria-current={s.id === sessionId ? 'true' : undefined}
                className={cn('w-full truncate px-3 py-1.5 pr-8 text-left text-[13px] hover:bg-accent/60', s.id === sessionId && 'bg-accent')}
              >
                {s.title}
              </button>
              <button
                type="button"
                aria-label={`Delete conversation ${s.title}`}
                onClick={async () => {
                  await deleteSession(snapshotId, s.id)
                  if (s.id === sessionId) onSession(null)
                  await client.invalidateQueries({ queryKey: ['assistant', snapshotId, 'sessions'] })
                }}
                className="absolute top-1.5 right-2 hidden rounded p-0.5 text-muted-foreground hover:text-foreground group-hover:block focus-visible:block"
              >
                <Trash2 className="size-3.5" />
              </button>
            </li>
          ))}
        </ul>
      </nav>
      <section aria-label="Conversation" className="flex min-w-0 flex-1 flex-col">
        <div className="min-h-0 flex-1 overflow-y-auto">
          <div className="mx-auto flex max-w-3xl flex-col gap-5 p-6 text-[13.5px]">
            {messages.length === 0 && !pending && (
              <div className="flex flex-col items-center gap-2 py-16 text-center text-muted-foreground">
                <Bot className="size-6" aria-hidden="true" />
                <p className="font-medium text-foreground">Ask about this codebase</p>
                <p className="max-w-md">
                  Answers are written only from source excerpts found for your question, and every citation is checked against
                  them. Select a node in the explorer and choose “Ask the assistant” to ask about it.
                </p>
              </div>
            )}
            {messages.map((m) =>
              m.role === 'user' ? (
                <UserBubble key={m.id} text={m.content} />
              ) : (
                <AssistantMessage key={m.id} message={m} onSource={onSource} />
              ),
            )}
            {pending && (
              <>
                <UserBubble text={pending.question} />
                <AssistantMessage
                  message={{
                    id: 'pending',
                    role: 'assistant',
                    content: pending.text,
                    citations: [],
                    sources: pending.sources,
                    invalidCitations: [],
                    ungrounded: false,
                    warnings: [],
                    model: null,
                    status: pending.error ? 'FAILED' : 'STREAMING',
                    createdAt: new Date().toISOString(),
                  }}
                  error={pending.error}
                  onSource={onSource}
                />
              </>
            )}
            <div ref={end} />
          </div>
        </div>
        <form onSubmit={send} className="border-t p-3">
          <div className="mx-auto flex max-w-3xl flex-col gap-2">
            {contextNode && context.data && (
              <span className="inline-flex w-fit items-center gap-1.5 rounded-full border px-2 py-0.5 text-xs">
                About <span className="font-mono">{context.data.node.name}</span>
                <button type="button" aria-label="Remove context" onClick={onClearContext} className="text-muted-foreground hover:text-foreground">
                  <X className="size-3" />
                </button>
              </span>
            )}
            {failure && (
              <p role="alert" className="text-[13px] text-destructive">
                {failure}
              </p>
            )}
            <div className="flex items-end gap-2">
              <Textarea
                value={draft}
                onChange={(e) => setDraft(e.target.value)}
                onKeyDown={keyDown}
                placeholder="How does an owner get saved? Which endpoints touch visits?"
                aria-label="Question"
                maxLength={2000}
                rows={2}
                className="min-h-[52px] resize-none text-[13.5px]"
              />
              {streaming ? (
                <Button type="button" variant="outline" onClick={() => abort.current?.abort()} aria-label="Stop">
                  <Square className="size-3.5" aria-hidden="true" /> Stop
                </Button>
              ) : (
                <Button type="submit" disabled={!draft.trim()} aria-label="Send">
                  <Send className="size-3.5" aria-hidden="true" /> Send
                </Button>
              )}
            </div>
          </div>
        </form>
      </section>
    </>
  )
}

function UserBubble({ text }: { text: string }) {
  return <div className="max-w-[85%] self-end rounded-lg bg-accent px-3 py-2 whitespace-pre-wrap">{text}</div>
}

function AssistantMessage({
  message,
  error,
  onSource,
}: {
  message: MessageView | (Omit<MessageView, 'status'> & { status: string })
  error?: string | null
  onSource: (s: SourceHit) => void
}) {
  const valid = useMemo(() => new Set(message.citations.map((c) => c.number)), [message.citations])
  const streaming = message.status === 'STREAMING'
  const sourceOf = (n: number) => message.sources.find((s) => s.number === n)

  return (
    <article aria-label="Answer" className="flex flex-col gap-2">
      {message.content ? (
        <Markdown
          text={message.content}
          renderCitation={(n, key) => {
            const s = sourceOf(n)
            // While streaming, any given source counts; once saved, only validated citations are clickable.
            const ok = s && (streaming || valid.has(n))
            return ok ? (
              <button
                key={key}
                type="button"
                onClick={() => onSource(s)}
                title={`${s.header}`}
                className="mx-0.5 rounded bg-primary/10 px-1 font-mono text-[11px] text-primary hover:bg-primary/20"
              >
                {n}
              </button>
            ) : (
              <span key={key} title="Not one of the sources given to the model" className="mx-0.5 rounded px-1 font-mono text-[11px] text-muted-foreground line-through">
                {n}
              </span>
            )
          }}
        />
      ) : streaming ? (
        <p className="flex items-center gap-2 text-muted-foreground">
          <Loader2 className="size-3.5 animate-spin" aria-hidden="true" />
          {message.sources.length ? `Reading ${message.sources.length} source excerpts…` : 'Searching the code…'}
        </p>
      ) : null}
      {message.warnings.map((w) => (
        <p key={w} role="alert" className="flex items-start gap-1.5 rounded-md border border-rose-500/40 bg-rose-500/5 px-2 py-1.5 text-xs text-rose-700 dark:text-rose-300">
          <AlertTriangle className="mt-0.5 size-3.5 shrink-0" aria-hidden="true" /> {w}
        </p>
      ))}
      {message.ungrounded && (
        <p role="note" className="flex items-center gap-1.5 text-xs text-amber-700 dark:text-amber-400">
          <AlertTriangle className="size-3.5" aria-hidden="true" /> This answer cites none of its sources. Check it against the code.
        </p>
      )}
      {message.invalidCitations.length > 0 && !message.ungrounded && (
        <p className="text-xs text-muted-foreground">
          Citation{message.invalidCitations.length > 1 ? 's' : ''} {message.invalidCitations.map((n) => `[${n}]`).join(' ')} did not
          match any source and {message.invalidCitations.length > 1 ? 'were' : 'was'} ignored.
        </p>
      )}
      {(error || message.status === 'FAILED') && (
        <p role="alert" className="text-xs text-destructive">
          {error ?? 'The answer could not be completed.'}
        </p>
      )}
      {message.status === 'CANCELLED' && <p className="text-xs text-muted-foreground">Stopped.</p>}
      {message.sources.length > 0 && (
        <details className="text-xs">
          <summary className="cursor-pointer text-muted-foreground hover:text-foreground">
            {message.sources.length} source excerpts{message.model ? ` · ${message.model}` : ''}
          </summary>
          <ol className="mt-1.5 flex flex-col gap-0.5">
            {message.sources.map((s) => (
              <li key={s.number}>
                <button type="button" onClick={() => onSource(s)} className="flex w-full gap-2 rounded px-1 py-0.5 text-left hover:bg-accent/60">
                  <span className="w-5 shrink-0 text-right font-mono text-muted-foreground">{s.number}</span>
                  <span className="truncate font-mono">{s.header}</span>
                  {s.suspicious && <SuspiciousBadge />}
                  <span className="ml-auto shrink-0 text-muted-foreground">{s.matchedBy.join(', ')}</span>
                </button>
              </li>
            ))}
          </ol>
        </details>
      )}
    </article>
  )
}

/** The excerpt contains text that addresses an AI assistant (possible prompt injection). */
function SuspiciousBadge() {
  return (
    <span
      className="shrink-0 rounded border border-rose-500/40 px-1 text-[10px] text-rose-700 dark:text-rose-300"
      title="Contains text that addresses an AI assistant (possible prompt injection). The assistant is told to treat it as data."
    >
      suspicious text
    </span>
  )
}

// ------------------------------------------------------------------ search

function CodeSearch({ snapshotId, contextNode, onSource }: { snapshotId: string; contextNode: number | null; onSource: (s: SourceHit) => void }) {
  const [text, setText] = useState('')
  const [query, setQuery] = useState('')
  const results = useCodeSearch(snapshotId, query, contextNode ? [contextNode] : [])
  return (
    <section aria-label="Code search" className="flex min-w-0 flex-1 flex-col">
      <form
        className="flex gap-2 border-b p-3"
        onSubmit={(e) => {
          e.preventDefault()
          setQuery(text.trim())
        }}
      >
        <div className="relative max-w-2xl flex-1">
          <Search className="pointer-events-none absolute top-1/2 left-2.5 size-3.5 -translate-y-1/2 text-muted-foreground" />
          <Input
            value={text}
            onChange={(e) => setText(e.target.value)}
            placeholder="Describe what you are looking for, or name a class or method"
            aria-label="Search code"
            maxLength={500}
            className="h-8 pl-8 text-[13px]"
          />
        </div>
        <Button type="submit" size="sm" disabled={!text.trim()}>
          Search
        </Button>
      </form>
      <div className="min-h-0 flex-1 overflow-y-auto p-3">
        {!query ? (
          <p className="text-center text-muted-foreground">
            Finds methods, classes and configuration by keywords, identifier parts and symbol names
            {' '}(“owner validation”, “OwnerController”, “datasource url”).
          </p>
        ) : results.isPending ? (
          <Spinner />
        ) : results.isError ? (
          <ErrorState message={results.error.message} onRetry={() => results.refetch()} />
        ) : results.data.length === 0 ? (
          <p className="text-center text-muted-foreground">Nothing found for “{query}”.</p>
        ) : (
          <ul className="mx-auto flex max-w-3xl flex-col gap-2" aria-label="Results">
            {results.data.map((s) => (
              <li key={s.chunkId}>
                <button type="button" onClick={() => onSource(s)} className="flex w-full flex-col gap-1 rounded-md border p-2.5 text-left hover:bg-accent/40">
                  <span className="flex gap-2 text-[12.5px]">
                    <span className="truncate font-mono font-medium">{s.header}</span>
                    {s.suspicious && <SuspiciousBadge />}
                    <span className="ml-auto shrink-0 text-[11px] text-muted-foreground">{s.matchedBy.join(', ')}</span>
                  </span>
                  {s.excerpt && (
                    <pre className="max-h-24 overflow-hidden font-mono text-[11.5px] leading-snug text-muted-foreground">{s.excerpt}</pre>
                  )}
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </section>
  )
}

function SourcePanel({ snapshotId, source, onClose }: { snapshotId: string; source: SourceHit; onClose: () => void }) {
  const { projectId } = useParams()
  return (
    <aside aria-label="Source" className="flex w-[440px] shrink-0 flex-col gap-2 overflow-y-auto border-l p-3">
      <div className="flex items-start gap-2">
        <p className="min-w-0 flex-1 font-mono text-[12px] break-words">
          {source.number > 0 && <span className="text-muted-foreground">[{source.number}] </span>}
          {source.header}
        </p>
        <button type="button" onClick={onClose} aria-label="Close source" className="text-muted-foreground hover:text-foreground">
          <X className="size-4" />
        </button>
      </div>
      {source.nodeId && (
        <Link
          to={`/p/${projectId}/explorer?snapshot=${snapshotId}&node=${source.nodeId}`}
          className="inline-flex w-fit items-center gap-1 text-xs underline-offset-2 hover:underline"
        >
          Open in explorer <ExternalLink className="size-3" aria-hidden="true" />
        </Link>
      )}
      <SourcePreview key={`${source.path}:${source.startLine}`} snapshotId={snapshotId} path={source.path} line={source.startLine} />
    </aside>
  )
}
