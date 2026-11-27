import { useQuery } from '@tanstack/react-query'
import { api, unwrap, type Schemas } from './http'

export type IssueList = Schemas['IssueList']
export type Issue = Schemas['Issue']
export type IssueEvidence = Schemas['IssueEvidence']
export type Report = Schemas['Report']
export type Severity = Issue['severity']
export type IssueType = Issue['type']

export function useIssues(snapshotId: string) {
  return useQuery({
    queryKey: ['insights', snapshotId, 'issues'],
    queryFn: () => unwrap(api.GET('/api/v1/snapshots/{snapshotId}/issues', { params: { path: { snapshotId } } })),
    staleTime: Infinity, // snapshots are immutable
  })
}

export function useReport(snapshotId: string) {
  return useQuery({
    queryKey: ['insights', snapshotId, 'report'],
    queryFn: () => unwrap(api.GET('/api/v1/snapshots/{snapshotId}/report', { params: { path: { snapshotId } } })),
    staleTime: Infinity,
  })
}

/** Same-origin download URL; the session cookie authorises it. */
export const reportMarkdownUrl = (snapshotId: string) => `/api/v1/snapshots/${snapshotId}/report/markdown`
