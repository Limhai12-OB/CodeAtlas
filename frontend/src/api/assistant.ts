import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, ApiError, fetchCsrf, resetCsrf, unwrap, type Problem, type Schemas } from './http'

export type AiStatus = Schemas['AiStatus']
export type IndexStatus = Schemas['IndexStatus']
export type SourceHit = Schemas['SourceHit']
export type Citation = Schemas['Citation']
export type MessageView = Schemas['MessageView']
export type SessionSummary = Schemas['SessionSummary']
export type SessionDetail = Schemas['SessionDetail']

export function useAiStatus() {
  return useQuery({
    queryKey: ['ai', 'status'],
    queryFn: () => unwrap(api.GET('/api/v1/ai/status')),
    staleTime: 30_000,
  })
}

export function useIndexStatus(snapshotId: string) {
  return useQuery({
    queryKey: ['assistant', snapshotId, 'index'],
    queryFn: () => unwrap(api.GET('/api/v1/snapshots/{snapshotId}/assistant/index', { params: { path: { snapshotId } } })),
    refetchInterval: (q) => (q.state.data?.state === 'EMBEDDING' ? 2000 : false),
  })
}

export function useBuildIndex(snapshotId: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: () => unwrap(api.POST('/api/v1/snapshots/{snapshotId}/assistant/index', { params: { path: { snapshotId } } })),
    onSuccess: (status) => client.setQueryData(['assistant', snapshotId, 'index'], status),
  })
}

export function useCodeSearch(snapshotId: string, query: string, nodes: number[]) {
  return useQuery({
    queryKey: ['assistant', snapshotId, 'search', query, nodes],
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/snapshots/{snapshotId}/assistant/search', {
          params: { path: { snapshotId }, query: { q: query, nodes: nodes.length ? nodes.join(',') : undefined } },
        }),
      ),
    enabled: query.trim().length > 0,
    placeholderData: keepPreviousData,
    staleTime: 60_000,
  })
}

export function useSessions(snapshotId: string) {
  return useQuery({
    queryKey: ['assistant', snapshotId, 'sessions'],
    queryFn: () => unwrap(api.GET('/api/v1/snapshots/{snapshotId}/chat/sessions', { params: { path: { snapshotId } } })),
  })
}

export function useSession(snapshotId: string, sessionId: string | null) {
  return useQuery({
    queryKey: ['assistant', snapshotId, 'session', sessionId],
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/snapshots/{snapshotId}/chat/sessions/{sessionId}', {
          params: { path: { snapshotId, sessionId: sessionId! } },
        }),
      ),
    enabled: sessionId !== null,
  })
}

export const createSession = (snapshotId: string) =>
  unwrap(api.POST('/api/v1/snapshots/{snapshotId}/chat/sessions', { params: { path: { snapshotId } }, body: {} }))

export const deleteSession = (snapshotId: string, sessionId: string) =>
  unwrap(api.DELETE('/api/v1/snapshots/{snapshotId}/chat/sessions/{sessionId}', { params: { path: { snapshotId, sessionId } } }))

export interface AnswerHandlers {
  onSources: (sources: SourceHit[]) => void
  onToken: (text: string) => void
  onDone: (message: MessageView) => void
  onError: (message: string) => void
}

/**
 * Asks a question and reads the Server-Sent Events answer (EventSource cannot POST, so this uses fetch).
 * Refusals before the stream starts (AI disabled, consent, busy) reject with an {@link ApiError}.
 * Aborting {@code signal} closes the connection, which stops generation on the server.
 */
export async function streamAnswer(
  snapshotId: string,
  sessionId: string,
  content: string,
  contextNodeIds: number[],
  handlers: AnswerHandlers,
  signal: AbortSignal,
): Promise<void> {
  const token = await fetchCsrf()
  const response = await fetch(`/api/v1/snapshots/${snapshotId}/chat/sessions/${sessionId}/messages`, {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream', [token.headerName]: token.token },
    body: JSON.stringify({ content, contextNodeIds }),
    signal,
  })
  if (!response.ok || !response.body) {
    if (response.status === 403) resetCsrf()
    let problem: Problem | null = null
    try {
      problem = (await response.json()) as Problem
    } catch {
      // not a problem document
    }
    throw new ApiError(response.status, problem)
  }
  const reader = response.body.pipeThrough(new TextDecoderStream()).getReader()
  let buffer = ''
  for (;;) {
    const { value, done } = await reader.read()
    if (done) break
    buffer += value
    let boundary: number
    while ((boundary = buffer.indexOf('\n\n')) >= 0) {
      dispatch(buffer.slice(0, boundary), handlers)
      buffer = buffer.slice(boundary + 2)
    }
  }
  if (buffer.trim()) dispatch(buffer, handlers)
}

export function dispatch(block: string, handlers: AnswerHandlers) {
  let event = 'message'
  const data: string[] = []
  for (const line of block.split('\n')) {
    if (line.startsWith('event:')) event = line.slice(6).trim()
    else if (line.startsWith('data:')) data.push(line.slice(5))
  }
  if (!data.length) return
  const payload = JSON.parse(data.join('\n'))
  if (event === 'sources') handlers.onSources(payload.sources)
  else if (event === 'token') handlers.onToken(payload.t)
  else if (event === 'done') handlers.onDone(payload)
  else if (event === 'error') handlers.onError(payload.message)
}
