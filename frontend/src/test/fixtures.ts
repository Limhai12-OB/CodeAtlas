import type { InventorySummary, SnapshotDetail, SnapshotView } from '@/api/analyses'
import type { ProjectSummary } from '@/api/projects'

/** Test fixtures for UI tests only. Never imported by application code. */

export const PROJECT_ID = '0d7f2a9e-2222-4c4d-8e8f-abcdefabcdef'
export const SNAPSHOT_ID = '5b1c0d2e-3333-4f00-9a9a-0123456789ab'
export const SHA = '3aae6ccdd35535054dc972439a461243d41655e2'

export function project(overrides: Partial<ProjectSummary> = {}): ProjectSummary {
  return {
    id: PROJECT_ID,
    name: 'petclinic',
    description: null,
    sourceType: 'GITHUB',
    repositoryUrl: 'https://github.com/spring-projects/spring-petclinic',
    defaultBranch: null,
    localPath: null,
    latestAnalysis: null,
    aiExternalConsent: false,
    createdAt: '2026-11-01T10:00:00Z',
    updatedAt: '2026-11-20T10:00:00Z',
    ...overrides,
  }
}

export function snapshot(overrides: Partial<SnapshotView> = {}): SnapshotView {
  return {
    id: SNAPSHOT_ID,
    projectId: PROJECT_ID,
    status: 'COMPLETED',
    stages: ['FETCH', 'EXTRACT', 'INVENTORY', 'PARSE', 'RESOLVE', 'FRAMEWORKS', 'PERSIST'],
    progress: { stage: null, done: 0, total: -1, message: null },
    cancelRequested: false,
    ref: 'main',
    commitSha: SHA,
    sourceLabel: 'spring-projects/spring-petclinic',
    engineVersion: '0.1.0-SNAPSHOT',
    errorMessage: null,
    createdAt: '2026-11-27T10:00:00Z',
    startedAt: '2026-11-27T10:00:01Z',
    finishedAt: '2026-11-27T10:00:09Z',
    ...overrides,
  }
}

export const inventory: InventorySummary = {
  buildSystem: 'MIXED',
  totals: { files: 132, bytes: 1_250_000, javaSourceFiles: 30, javaTestFiles: 20, sourceFiles: 30, testFiles: 20 },
  languages: [
    { language: 'Java', files: 50, bytes: 400_000 },
    { language: 'HTML', files: 20, bytes: 90_000 },
  ],
  modules: [
    { name: 'spring-petclinic', path: '', buildSystem: 'MIXED', buildFile: 'pom.xml', parentPath: null, declaredModules: [] },
  ],
  sourceRoots: [
    { path: 'src/main/java', modulePath: '', language: 'Java', test: false },
    { path: 'src/test/java', modulePath: '', language: 'Java', test: true },
  ],
  skipped: { count: 0, byReason: [], sample: [] },
  excluded: { count: 0, sample: [] },
  stagesCompleted: ['INVENTORY', 'PARSE', 'RESOLVE', 'FRAMEWORKS'],
  limitations: ['.gitignore rules are not applied.'],
}

export const code: NonNullable<SnapshotDetail['code']> = {
  filesParsed: 50,
  filesWithErrors: 0,
  nodes: [
    { kind: 'MODULE', count: 1 },
    { kind: 'PACKAGE', count: 7 },
    { kind: 'CLASS', count: 41 },
    { kind: 'INTERFACE', count: 3 },
    { kind: 'METHOD', count: 220 },
    { kind: 'CONSTRUCTOR', count: 12 },
    { kind: 'FIELD', count: 96 },
  ],
  edges: [
    { kind: 'CALLS', total: 610, resolved: 300, inferred: 60, external: 250 },
    { kind: 'EXTENDS', total: 20, resolved: 14, inferred: 0, external: 6 },
  ],
  calls: { total: 1714, resolved: 316, inferred: 68, external: 1081, jdk: 245, unresolved: 4, classifiedPercent: 99.8 },
  typeReferences: { total: 625, resolved: 222, inferred: 0, external: 129, jdk: 274, unresolved: 0, classifiedPercent: 100 },
  diagnostics: [{ kind: 'UNRESOLVED_CALL', count: 4 }],
  topUnresolved: [{ category: 'UNRESOLVED_CALL', subject: 'value.getId()', count: 1 }],
  diagnosticSample: [
    { category: 'UNRESOLVED_CALL', filePath: 'src/test/java/ClinicServiceTests.java', line: 234, message: 'Could not resolve the target of value.getId()' },
  ],
  hotspots: [
    { key: 'type:org.example.Owner', name: 'Owner', qualifiedName: 'org.example.Owner', kind: 'CLASS', fanIn: 12, fanOut: 3 },
  ],
  limitations: ['The code graph is computed but not stored or browsable yet; the Architecture Explorer arrives in M4–M5.'],
}

export function detail(view: SnapshotView = snapshot()): SnapshotDetail {
  return {
    snapshot: view,
    summary: view.status === 'COMPLETED' ? inventory : null,
    code: view.status === 'COMPLETED' ? code : null,
    metrics:
      view.status === 'COMPLETED'
        ? {
            fetchMs: 4200,
            extractMs: 300,
            inventoryMs: 120,
            parseMs: 240,
            resolveMs: 210,
            frameworksMs: 12,
            persistMs: 81,
            totalMs: 5100,
            archiveEntries: 180,
            extractedBytes: 1_300_000,
            graphNodes: 467,
            graphEdges: 1222,
            storedFiles: 121,
            storedSourceBytes: 1_065_741,
          }
        : null,
  }
}

/** Minimal EventSource stand-in: tests push server events with {@link FakeEventSource.emit}. */
export class FakeEventSource {
  static instances: FakeEventSource[] = []
  readonly url: string
  closed = false
  private listeners = new Map<string, ((e: MessageEvent<string>) => void)[]>()

  constructor(url: string) {
    this.url = url
    FakeEventSource.instances.push(this)
  }

  addEventListener(type: string, listener: (e: MessageEvent<string>) => void) {
    this.listeners.set(type, [...(this.listeners.get(type) ?? []), listener])
  }

  emit(type: string, data: unknown) {
    const event = new MessageEvent<string>(type, { data: JSON.stringify(data) })
    this.listeners.get(type)?.forEach((l) => l(event))
  }

  close() {
    this.closed = true
  }
}
