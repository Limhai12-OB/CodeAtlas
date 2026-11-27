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
| 2026-11-27 | M0 | Architecture docs drafted; awaiting sign-off before M1 scaffolding |
