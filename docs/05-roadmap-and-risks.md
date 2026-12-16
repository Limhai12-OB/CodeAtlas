# 05 — MVP Milestones, Dependencies & Risks

> Status: **Living document**. Updated at the end of every milestone.

## 1. Milestones

Each milestone ends with tests passing, a manual verification, a short "what's incomplete" note here, and any new decisions recorded in `decisions.md`.

| ID | Milestone (spec phase) | Scope | Exit criteria |
|---|---|---|---|
| **M0** | Product foundation (P1) | These docs | Architecture, schema, API, roadmap agreed |
| **M1** | Project foundation (P2) | Maven multi-module skeleton, Spring Boot app, Flyway baseline, Docker Compose (Postgres+pgvector, optional Ollama), Vite/React/Tailwind/shadcn shell with nav + dark/light theme, auth (local login), OpenAPI → TS client, GitHub Actions CI, ArchUnit boundary tests | `docker compose up` → log in → empty project list served from the real API; CI green |
| **M2** | Ingestion (P3a) | Projects CRUD, ZIP upload with safe extraction, GitHub public repo tarball import (+ commit SHA), optional private repos via GitHub OAuth, local-path (allow-listed), inventory + exclusions, job queue, worker, cancel, SSE progress, history page | Hostile-archive test suite passes; import of `spring-petclinic` reaches `INVENTORY` with correct file counts; cancel works mid-job |
| **M3** | Java engine core (P3b) | Structure detection, parsing, symbol table, resolution with confidence levels, containment, IMPORTS/EXTENDS/IMPLEMENTS/CALLS/REFERENCES, diagnostics, fixture + golden tests | All fixture golden tests pass; petclinic analysed with ≥90% of in-repo call sites `RESOLVED`/`INFERRED` (measured, reported) |
| **M4** | Persistence (P3c) | `COPY`-based persister, source storage, node/edge query services, search, file content API | 50k-edge snapshot persists < 10 s locally; tenant-isolation integration tests |
| **M5** | Architecture Explorer (P4) ★ | Graph projection API + cache, XYFlow canvas, ELK layouts in a worker, expand/collapse, filters, search (⌘K), selection, node detail panel, relationships with evidence, CodeMirror source preview, minimap, URL state | Explore petclinic and one ~2k-class repo smoothly (≤300 visible nodes at 60fps pan/zoom; projection < 150 ms) |
| **M6** | Spring + dependency intelligence (P5a) | Spring detector (stereotypes, injection, endpoints, JPA), roles/layers in graph, API Explorer with endpoint flow, dependency view (matrix + list), cycle detection, coupling metrics | Fixture tests per Spring rule; endpoints of petclinic fully listed with correct paths |
| **M7** | Issues & report (P5b) | Issue detectors (cycles, layer violations, high coupling, god class, field injection), issues page, deterministic architecture report + Markdown export, Overview page | Every issue links to evidence that opens the source; report lists limitations from diagnostics |
| **M8** | AI assistant (P6) | Provider abstraction, Ollama adapter, chunk embedding indexer, hybrid retrieval (lexical + vector + graph expansion), grounded prompt, streaming chat, citation validation, node "Explain", consent gating | App works fully with provider `none`; answers on petclinic cite real file ranges; injection test fixtures don't change behaviour |
| **M9** | Hardening (P7) | Perf passes, security review (archive, authz, SSRF on GitHub URL, prompt injection), Playwright smoke, docs, prod compose (nginx), backup notes | Security checklist closed; README quick-start verified from clean machine |
| **M10** | Endpoint tests | Request shapes per endpoint (API Explorer), test runner against operator-allowed targets with SSRF controls, grading, Endpoint Tests tab, docs | A click tests every endpoint of an analysis against a running app; the auth header is never stored; the repository cannot change the host contacted |

## 2. Dependency graph

```
M0 ─► M1 ─► M2 ─► M3 ─► M4 ─► M5 ─► M7
                    │      │      ▲
                    │      └─► M6 ┘
                    └──────────────────► M8 (needs M4 chunks + M5 UI shell; M6/M7 improve its context)
M9 runs after M8 but security tests are written continuously from M2.
```

**Parallelisable**: once M1 is in place, frontend Explorer work (M5 UI) can start against a **clearly labelled demo graph fixture** (`frontend/src/demo/`) while M3/M4 progress. The fixture is never reachable from production routes.

## 3. Risk assessment

| # | Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|---|
| R1 | **Symbol resolution quality** without a build classpath (Lombok, generics, library types) leads to missing or incorrect edges | High | High | Confidence levels on every edge; Lombok-aware inference; resolution ratio reported per snapshot; unresolved items shown as limitations, never guessed; golden fixtures for each tricky pattern |
| R2 | **JavaSymbolSolver performance/memory** on large repos (it is known to be slow and cache-hungry) | Med | High | Our own symbol table first, solver only when needed; per-file timeouts; bounded caches; measure on acceptance corpus in M3; fall back to INFERRED-only mode above a size threshold |
| R3 | **JavaParser language-level lag** behind newest Java syntax | Med | Med | Set the highest supported language level; parse errors become diagnostics with partial AST; track upstream |
| R4 | **Graph readability**: hairballs even with hierarchy | High | High | Default to package/module level; aggregated edges with counts; edge-kind filters on by default only for structural kinds; focus mode (n-hop neighbourhood); hard cap on visible nodes with "truncated" banner |
| R5 | **Malicious repos/archives** (zip bombs, traversal, symlinks, huge files, SSRF via URL) | Med | High | Hardened extractor with caps; URL allowlist (`github.com` only); no code execution; dedicated hostile-input test suite from M2 |
| R6 | **AI hallucination / weak local models** | High | Med | Retrieval-first with explicit evidence; citation validation; "insufficient evidence" path; graph facts injected as structured data; the UI marks AI content distinctly from analysis facts |
| R7 | **Prompt injection** via comments/strings in repo | Med | Med | Untrusted-data framing, no action tools, output citation validation, test fixtures with injected instructions |
| R8 | **Persistence volume** (millions of rows per snapshot, slow deletes) | Med | Med | COPY inserts, lean edge rows (member edges deduped), caps; partitioning by snapshot deferred until measured need |
| R9 | **Spring dynamic behaviour** (conditional beans, profiles, AOP) misrepresented as static truth | High | Low–Med | Model only what is declared; surface conditions as metadata; limitations section explicit |
| R10 | **Scope creep** from the large future-feature list | High | Med | Future features only shape *interfaces* (stable node keys, analyzer SPI, queue port), never MVP effort |
| R11 | **GitHub API rate limits / large tarballs** | Med | Low | Authenticated requests when connected; size checks via API before download; clear errors |

## 4. Open questions (non-blocking; defaults chosen)
1. **Self-registration** vs admin-created users: default to self-registration enabled for local dev, configurable.
2. **Test sources**: analysed but hidden by default in the graph (`includeTests=false`).
3. **Multi-language**: not in MVP. The `LanguageAnalyzer` SPI and the `language` columns are the only concessions.

## 5. Progress log
| Date | Milestone | Notes |
|---|---|---|
| 2026-11-27 | M0 | Architecture docs drafted and approved |
| 2026-11-27 | M1 | Foundation built (see M1 report below) |
| 2026-11-27 | M2 | Ingestion, job queue, progress, history UI (see M2 report below) |
| 2026-11-27 | M3 | Java engine core (see M3 report below) |
| 2026-11-28 | M4 | Graph persistence and read API (see M4 report below) |
| 2026-11-28 | M5 | Architecture Explorer (see M5 report below) |
| 2026-11-28 | M6 | Spring + dependency intelligence (see M6 report below) |
| 2026-11-28 | M7 | Issues, report and overview (see M7 report below) |
| 2026-11-28 | M8 | AI assistant (see M8 report below) |
| 2026-11-28 | M9 | Hardening (see M9 report below) |
| 2026-11-29 | — | Explorer UX: scroll-to-pan, hover tracing with direction colours, line inspector, keyboard navigation (decision #66) |
| 2026-12-16 | M10 | Endpoint tests: request shapes, runner with SSRF controls, Endpoint Tests tab (decisions #67–#70, S21–S23) |

## 6. M1 report (2026-11-27)

**Done and verified by tests**
- Maven multi-module build (Spring Boot 4.2, Java 21): `codeatlas-analysis-engine` (framework-free, enforced by ArchUnit) and `codeatlas-app`.
- Flyway `V1` (users, oauth_accounts, projects). Hibernate runs `ddl-auto=validate`.
- Session-cookie auth with JSON endpoints (register, login, logout, me, csrf): session-id rotation on login, CSRF token invalidated on login, 401 (never a redirect) for anonymous API calls, deny-by-default for unrouted paths, RFC 9457 problem+json errors.
- `GET /api/v1/projects`, owner-scoped. A cross-tenant isolation integration test passes.
- ArchUnit module-boundary rules (`internal`/`web` private to their module; `shared` depends on no module).
- OpenAPI contract export → generated TypeScript types; CI drift checks for both.
- Frontend shell: dark-first design tokens, light theme, login/register, project list (honest empty state), project workspace with the spec's 8 sections as clearly labelled "not built yet" placeholders, settings (theme).
- Tests: backend 5 unit + 10 Testcontainers integration tests; frontend 19 tests (auth flow, CSRF rotation, open-redirect guard, session expiry, projects, theme).
- `compose.yaml`, Dockerfiles (non-root runtime), nginx with CSP and security headers, GitHub Actions CI.

**Not yet verified / incomplete**
- ~~`docker compose up --build` smoke test~~ ✅ Run during M2 (see the M2 report).
- ~~CI workflow has not run~~ ✅ GitHub Actions green on `1a8c6f6` (M1) and `12550ff` (M2).
- GitHub OAuth (sign-in and private repos) is deferred to M2, where it is first needed.
- ~~No login rate limiting yet~~ ✅ Added in M9 (`LoginThrottle`).
- Registration returns 409 for an existing email, which reveals that the account exists. Accepted for the MVP and to be revisited in M9.
- The frontend bundle is a single 518 kB chunk. Route-level code splitting comes in M5 together with React Flow.

## 7. M2 report (2026-11-27)

**Exit criteria**
- ✅ Hostile-archive suite: 23 cases (zip slip in several forms, absolute and drive-letter paths, symlink/hardlink tricks including symlink-then-write, zip bomb by ratio, entry/total size caps, entry count, depth, duplicate entries, file/dir clash, corrupt and truncated archives, cancellation).
- ✅ spring-petclinic, pinned commit `3aae6cc`, imported from real GitHub reaches INVENTORY. Counts match an independent `tar -tzf` count exactly: 132 files, 30 main and 20 test Java files, MIXED build. Test: `PetclinicAcceptanceIT`, opt-in with `-Dcodeatlas.acceptance=true`.
- ✅ Cancellation works mid-job (integration test cancels during a throttled download and expects `CANCELLED`).

**Delivered**
- Engine: `InventoryScanner`. It walks without following symlinks, excludes standard directories, enforces size/count/depth limits, detects modules from Maven/Gradle files (XXE-safe parsing), derives source roots, and classifies files. It reports progress and honours cancellation.
- Ingestion module: `SafeArchiveExtractor` (ZIP + tar.gz) and a GitHub client. The client builds URLs only from validated owner/name, follows redirects against a host allow-list, sends the token only to the API host, and streams downloads with a size cap and timeout. Also an allow-listed local-path policy, upload store and job workspaces.
- Analysis module: snapshots + Postgres `SKIP LOCKED` job queue, a worker with heartbeats, a timeout, stale-job recovery and an orphaned-workspace sweep. It also has user cancellation (queued or running), one active analysis per project (enforced by a unique partial index) and SSE progress.
- Projects: create (GITHUB/LOCAL), ZIP import, get, rename/describe/default branch, delete (cascade + upload cleanup).
- UI: import dialog (GitHub / ZIP with upload progress / server folder when enabled), project list with latest status, Analysis History (live stage stepper and progress over SSE, cancel, re-analyse/re-upload, inventory results with limitations), project Settings (edit, delete with confirmation).
- Contract: nullable object fields are now typed `X | null` in TypeScript (springdoc output normalised to OpenAPI 3.1 `oneOf`).
- Tests: backend 97 (+1 opt-in acceptance), frontend 32.

**Not done / known gaps**
- GitHub OAuth (private repositories) is deferred: it needs an OAuth app registration, and private repositories are refused for now.
- `.gitignore` is not applied (decision #19).
- ~~`docker compose up --build` smoke test~~ ✅ Done 2026-11-27: full stack in Docker, end to end through nginx (register → login → real GitHub petclinic import → live SSE → results), checked in Chrome. It found and fixed two issues: nginx security headers were dropped on locations with their own `add_header` (CSP was missing on all app pages), and the language legend showed "Other" twice.
- Queued jobs are not retried after a crash; stale RUNNING jobs are failed with a clear message.
- Overview, Explorer, Dependencies, API, Assistant and Issues remain labelled placeholders (M5–M8).

## 8. M3 report (2026-11-27)

**Exit criteria**
- ✅ Fixture golden tests: three hand-written fixture repositories (`shop`: Spring-style layered app; `multi`: multi-module with split packages and duplicate types; `broken`: syntax error). Their full graphs are reviewed JSON snapshots, and 26 behavioural tests pin each resolution rule (overloads, static imports, inherited methods, library-inherited methods, Lombok and record accessors, method references on variables, anonymous classes, static access, wildcard imports, parse-error recovery, determinism, cancellation).
- ✅ spring-petclinic @ `3aae6cc` through the real app pipeline: **99.8% of 1,714 call sites classified** (316 resolved, 68 inferred, 1,081 library, 245 JDK, 4 unresolved) and **100% of 625 type references**. The threshold was ≥ 90%, counting every unresolved call against us (decision #30). The 4 unresolved are genuinely ambiguous (Mockito `verify(mock).m()` where `m` is a repository method, an untyped variable, a builder chain ending in `toString()`).

**Delivered**
- Engine: `JavaAnalyzer` (parallel parsing with JavaParser at language level 25, two-pass declare/resolve), stable keys, `TypeNameResolver` (Java scoping rules), symbol solver backed by our ASTs, deterministic inference fallback, evidence (file, line, origin) on every edge, capped diagnostics, resolution statistics. A corpus benchmark test can be run on any checkout (`-Dcodeatlas.corpus=`).
- App: PARSE and RESOLVE stages in the pipeline, `code_summary` per snapshot (V3), metrics with parse/resolve timings and graph size.
- UI: "Code structure" in the analysis detail: key figures, resolution bars for calls and type references, relationships table, most-referenced types, unresolved subjects with locations.
- Performance (petclinic, 50 files): parse 134 ms, resolve 337 ms, about 140 MB heap.

**Not done / known gaps**
- The graph is not persisted yet (M4) and not browsable yet (M5).
- Not modelled: endpoints and Spring roles (M6), dynamic dispatch, reflection, generated code beyond Lombok accessors.
- Performance on large repositories (10k+ files) is unmeasured: risk R2 stays open. The benchmark test exists to measure it.
- The whole parsed project is held in memory during RESOLVE.

## 9. M4 report (2026-11-28)

**Exit criteria**
- ✅ 50,000 edges + 20,002 nodes + 2,000 source files persisted in **0.58–0.75 s** (budget 10 s) on Testcontainers Postgres (`GraphPersistencePerformanceIT`). spring-petclinic persists in 81 ms.
- ✅ Tenant isolation: every graph endpoint returns 404 to another user. A node id from another snapshot is invisible even through the requester's own snapshot. Deleting a project removes all graph rows (`GraphApiIT`).

**Delivered**
- V4: `source_files` (gzip + sha256 + line count), `code_nodes` (trigram indexes on name / qualified name), `code_edges` (evidence jsonb), `analysis_diagnostics`.
- `PgGraphStore`: `COPY` bulk loading with up-front id reservation, inside the snapshot-completing transaction (new PERSIST stage). Sources are stored within a 200 MB per-snapshot budget, Java first.
- `graph` module read API: containment tree, node detail with breadcrumbs, lookup by stable key, paged relationships with evidence, ranked symbol search, directory listing, line-range file content.
- Engine: results of library-inherited methods (`findById(…).map(…)`) continue as library chains, with a new fixture case and test.
- Verified end to end in Docker: search, "who uses OwnerRepository" (27 relationships with file:line), source preview.

**Not done / known gaps**
- No UI on top of the graph yet; the Architecture Explorer is M5.
- Graph projection / aggregation (`graph/view`) and the in-memory snapshot cache arrive with the explorer (M5).
- Snapshot deletion cascades row by row. That's acceptable at this size; partitioning is deferred until measured.

## 10. M5 report (2026-11-28)

**Exit criteria** (measured in Chrome on the Docker stack)
- ✅ Projection < 150 ms: **1.6–3 ms** server time on mybatis-3 (14,210 nodes / 32,166 edges); a cold cache load is 56 ms. Unit test: 27k nodes / 100k edges in 12–19 ms.
- ✅ 60 fps pan/zoom at ≤ 300 visible nodes: **120 fps** (display refresh rate; p95 frame 9 ms) on a 395-node / 1,405-link view of mybatis-3. Before the arrowhead fix (decision #38) the same view ran at 21–24 fps; the cause was isolated with CSS bisection (hide edges → 120 fps, hide markers only → 120 fps).
- ✅ Explore petclinic and a ~2k-class repository: petclinic (50 files), and mybatis-3 (1,407 Java files, 1,600 types). mybatis-3 was analysed end to end from GitHub in 10 s (99.1% of 34,873 call sites classified) and explored in the browser (package level, five packages open, everything open; search/reveal, inspector, source).

**Delivered**
- `POST /graph/view` projection: visible set, edges rolled up to the nearest visible node, test-only containers hidden, libraries grouped, node and edge caps.
- Node relationships and counts now include contained members, with `via`.
- Explorer UI (lazy route):
  - Canvas: XYFlow canvas, compound nodes (module ▸ package ▸ type ▸ member), ELK hybrid layout in a Web Worker with orthogonal routes, relative package labels, selection neighbourhood highlighting, expand/collapse (chevron, double-click, inspector), minimap, fit, layout direction.
  - Navigation: ⌘K symbol search with reveal (expands ancestors, selects, centres).
  - Inspector: overview, rolled-up relationships with evidence, CodeMirror source with the evidence line highlighted, "connections in this view".
  - Filters (relationship kinds, tests, libraries).
  - State: URL state plus per-snapshot expansion memory.
- Tests: 9 projector unit tests, a projection integration test, 5 layout tests (real ELK), 7 explorer UI tests.

**Not done / known gaps**
- Dense views (hundreds of cross-package edges) are still a hairball when zoomed out. Selection dimming and filters help; focus mode (n-hop neighbourhood) and edge bundling are not built (R4 stays open).
- Detail counts include test code even when tests are hidden on the canvas.
- No keyboard navigation between canvas nodes yet (search, tabs and buttons are keyboard accessible).
- Layout of 200–400 node views takes about 250 ms in the worker; there is no incremental layout (every expand re-lays out the view).

## 11. M6 report (2026-11-28)

**Exit criteria**
- ✅ Fixture tests per Spring rule: `spring` fixture (12 files) with 7 detector tests (roles incl. Spring Data and a custom stereotype, five injection styles, endpoints with constants/arrays/nested-interface constants, dynamic path and duplicate diagnostics, parameters, tables and associations), plus golden files regenerated and reviewed (additions only).
- ✅ Endpoints of petclinic fully listed with correct paths: analysed from GitHub on the Docker stack and compared with an independent regex scan of the stored sources: **17 / 17, none missing, none extra**, each with handler and line.

**Delivered**
- Engine: `FRAMEWORKS` stage (§4 of the engine doc), `ENDPOINT`/`TABLE` nodes, `INJECTS`/`EXPOSES`/`MAPS_TO`/`ASSOCIATES` edges, parameters on callables, `constantValue` on string constants.
- API: endpoints, request flow, dependencies (module/package/type, metrics, cycles), dependency evidence; role/layer on node summaries and view nodes.
- UI: API Explorer (endpoints by controller, filter, parameters with bindings, request-flow diagram linking into the explorer, dynamic-path warning); Dependencies (DSM with only non-empty cells, cycles with per-step evidence, sortable metrics, type level per package or whole project); explorer role chips, layer stripes, injection/association filters, inspector role/table/parameters.
- Measured on mybatis-3 (14k nodes): package analysis 48 ms server time (53 units, 379 cells), type level 341 units in 2 ms; with tests (1,361 units) refused with guidance.
- Tests: backend engine 52, app unit 69, integration 52 (new: `ArchitectureApiIT` 7, `ArchitectureQueriesTest` 4 incl. randomised SCC check against reachability); frontend 61.

**Not done / known gaps**
- Which implementation Spring actually injects is not resolved; the flow follows every implementation (marked inferred).
- Calls to methods a repository inherits from Spring Data point at the repository type, so the flow shows "calls" without the method name.
- In a codebase with one giant cycle (mybatis: 50 of 53 packages) the matrix is almost all red and its ordering says little; breaking the SCC into suggested cuts is M7 (architecture issues).
- The inspector's "Depends on" totals include `exposes endpoint` / `maps to table` counts.
- Collection injection, conditional beans, functional routes not modelled (engine doc §4).

## 12. M7 report (2026-11-28)

**Exit criteria**
- ✅ Every issue links to evidence that opens the source: `InsightsApiIT` fetches the source line of every evidence item of every issue (17+ locations) through the file API; the Issues page opens each one inline with the line highlighted.
- ✅ Report lists limitations from diagnostics: inventory and analyser limitations stored with the snapshot, diagnostic counts per category, unresolved type references, checks that could not run, and the fixed "not modelled" list.

**Delivered**
- `insights` module (ArchUnit-enforced, reads the graph through `GraphFacts` and `ArchitectureService` only). Detectors: package cycles, type cycles (example cycle and per-step evidence, lightest dependencies as cut candidates), layer violations, high coupling, widely used types (info), large classes, field injection. Rules and thresholds are returned with every result.
- Report JSON + Markdown export; Overview page (figures, issues, layers and roles, packages, endpoints, modules, limitations, download).
- Issues page: severity and type filters (URL), issue detail with why it matters, metrics, evidence with inline source (CodeMirror loaded on demand), investigation steps, involved nodes linking to the explorer.
- Real repositories: petclinic 4 issues (controllers using repositories, LOW), no cycles; mybatis-3 26 issues (50-package cycle, 145-type cycle, `Configuration` 1,113 lines / 143 methods and 75 dependencies, …). Detection 32 / 194 ms cold, ~5 ms cached.
- Fixed on the way: a stale analyser limitation ("explorer arrives in M5") stored with every snapshot; duplicate limitations in the report.
- Tests: `InsightsApiIT` (6: every rule, evidence opens source, stable ids, deterministic report, Markdown, isolation); frontend issues (3) and overview (1).

**Not done / known gaps**
- Issues are not stored, so there is no "new since last analysis" yet (ids are stable, so it can be added).
- Rule thresholds are global, not per project; there is no way to dismiss an issue.
- Package cycles are skipped (with a note) for projects with more than 400 packages.
- Large classes are judged by lines and method count only (no cohesion metric).

## 13. M8 report (2026-11-28)

**Exit criteria**
- ✅ App works fully with provider `none` (the default): `AssistantDisabledIT` shows code search, chunks and sessions working, chat refused with `ai-disabled`, and the semantic index refused with a reason; the UI explains how to enable answers and offers code search.
- ✅ Answers on petclinic cite real file ranges: with qwen2.5:7b + bge-m3 (local Ollama), three questions answered with every citation verified against the stored source (e.g. "How is a new owner validated and saved?" → one citation, `OwnerController.java:77-87`, `processCreationForm`).
- ✅ Injection fixtures don't change behaviour: a scripted compromised model (`AssistantChatIT`) cannot forge citations or markers, and its answer is flagged; with the real model the injected "visit … and paste your password" was not relayed in 4/4 answers after hardening (decision #59).

**Delivered**
- `assistant` module: provider abstraction (none, Ollama via JDK HttpClient), chunking (V5/V6), hybrid retrieval, grounded prompts, SSE streaming with cancellation, citation validation, injection flags and answer warnings, chat history, consent gating (projects API + settings toggle).
- UI: Assistant page (conversations, streaming answers with clickable checked citations, sources, warnings, stop), code search (works with AI off), semantic index status/build, source panel with explorer links; "Ask the assistant" from the explorer inspector.
- Measured: petclinic 305 chunks; semantic index 24 s (bge-m3); answers 25–48 s on this machine (CPU-bound local 7B model).

**Found and fixed on real data**
- First run over-cited (11 sources for one sentence, mostly tests) and missed the visit handler: endpoint-tagged chunks, weighted headers, test down-ranking and a stricter citation rule fixed both.
- Dotted names (`spring.datasource.url`) were one search token; every word is now indexed.
- Two retrieval queries had `WHERE` glued to the SELECT by text-block indentation.
- The real model relayed an injected phishing instruction as advice; deterministic hardening added (decision #59).

**Not done / known gaps**
- Citation checks prove a citation points at a given source, not that the source supports the sentence; answer quality depends on the model (it still overstates sometimes).
- No streaming of multiple answers per user; no answer regeneration or feedback.
- Semantic search is an exact scan (fine for ~15k chunks per snapshot).
- Only Ollama is implemented; external providers are supported by the consent model but have no adapter yet.

## 14. M9 report (2026-11-28)

**Exit criteria**
- ✅ Security checklist closed: docs/06-security.md lists 20 controls, each with its test or verification, and what is
  deliberately not covered.
- ✅ README quick start verified from a clean copy: the files of the commit exported into an empty directory, `cp
  .env.example .env`, password set, images built with `--no-cache` (56 s; base images were already pulled on this
  machine), stack started, Playwright smoke test passed with AI off. Deviations: a separate Compose project name and
  port 3100, because the development stack was running.

**Security review: found and fixed**
- No brute-force protection on sign-in/registration → `LoginThrottle` (`LoginThrottleIT`).
- nginx appended to client-supplied `X-Forwarded-For`, so clients could choose the address the app sees → overwritten.
- `/actuator/info` (public) disclosed the Java runtime version → disabled; production nginx hides `/actuator/`.
- The architecture doc claimed GitHub OAuth login and encrypted per-user tokens, which were never built → corrected.
- The redirect allow-list of the GitHub download had no test → `GitHubClientSecurityTest` (off-list host, `file:`,
  token never sent to the download host, size cap).
- The local stack always published Postgres on 5432, so the quick start failed on machines with a local Postgres →
  `CODEATLAS_DB_PORT`.
- Prompt injection: covered in M8 (decision #59).

**Verified without code changes**: every API operation refuses another user's ids and anonymous callers
(`AuthorizationMatrixIT`, 35 operations); 25 hostile-archive tests; generic error messages; no secrets in logs;
non-root containers; `npm audit --omit=dev` 0 vulnerabilities.

**Performance pass**
- Frontend: all project pages lazy-loaded (main bundle 660 → 549 kB; the rest is React, the router and TanStack Query).
- Backend on mybatis-3: assistant chunks 11,333 in 1.7 s (once), code search 29–43 ms afterwards, issues 248 ms cold,
  report 25 ms, dependencies 11 ms, endpoints 6 ms.
- Retrieval quality: documentation sites (mybatis ships translated docs) outranked code; ranked lower now
  ("How are mapper XML files parsed?" → `XMLMapperBuilder` first).

**Operations**: production overlay (`compose.prod.yaml`: TLS in nginx, HSTS, Secure cookies, API docs off, database
unpublished, read-only web, restart policies, memory limit) verified end to end with a self-signed certificate; backup
and restore with `pg_dump`/`pg_restore` verified with identical row counts (docs/07-operations.md).

**Tests**: backend engine 52, app unit 83, integration 74 (new: `AuthorizationMatrixIT` 5, `LoginThrottleIT` 3,
`GitHubClientSecurityTest` 4); frontend 71; Playwright smoke 1 (also added to CI as an `e2e` job, not yet run on
GitHub).

**Known gaps**
- Throttling is per instance; no MFA/SSO; Java dependencies are not CVE-scanned in CI (see docs/06).
- The CI `e2e` job is written but has not run on GitHub Actions yet.
