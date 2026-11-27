# Architecture Decision Log

Short-form ADRs. Status: `Proposed` → `Accepted` → (`Superseded by #n`).

| # | Decision | Status | Rationale | Revisit when |
|---|---|---|---|---|
| 1 | **Modular monolith** with `api`/`worker` roles from one jar | Proposed | One team; boundaries enforced by ArchUnit; worker role gives isolation for heavy/untrusted work without distributed-system cost | Analysis load needs independent scaling beyond a 2nd container |
| 2 | **Analysis engine is a framework-free Java library** with `LanguageAnalyzer` / `FrameworkDetector` SPIs | Proposed | Testable with fixtures alone; reusable as CLI/CI later; new languages plug in | — |
| 3 | **JavaParser + JavaSymbolSolver** for Java (not Tree-sitter) | Proposed | Need type and method resolution, not just syntax; pure JVM. Tree-sitter remains the likely choice for TS/Python analyzers | Resolution perf unacceptable on large repos (R2) |
| 4 | **Never execute repository code or builds**; no classpath resolution | Proposed | Security principle; consequence: library types are `EXTERNAL`/`INFERRED` | Possibly an opt-in sandboxed dependency resolver later |
| 5 | **Postgres `SKIP LOCKED` job queue** behind `AnalysisJobQueue` port; no RabbitMQ in MVP | Proposed | Spec says "when needed"; transactional with snapshot state; less infrastructure | Multiple worker hosts with high job rates or cross-service events |
| 6 | **GitHub import via tarball API**, not `git clone` | Proposed | No hooks/submodules/LFS surprises; size check before download; exact commit SHA. History is not needed until the time-machine feature | Commit-comparison features (then JGit, bare fetch, no checkout hooks) |
| 7 | **Analysed sources stored in Postgres** (gzip) | Proposed | Uniform access control and lifecycle; workspace stays ephemeral | Storage growth → object storage |
| 8 | **Spring stereotypes are roles on type nodes**, not node kinds | Proposed | Orthogonal filters; a type keeps one kind | — |
| 9 | **Stable `node_key`** per node, independent of DB IDs | Proposed | Enables snapshot diffing, impact analysis and the time machine later at no MVP cost | — |
| 10 | **Server-side hierarchical projection** over an in-memory immutable snapshot cache | Proposed | Keeps the browser light; O(edges) projections; immutability means no invalidation | Repos beyond ~50k types |
| 11 | **Thin in-house AI provider interfaces** (+ Ollama REST), not Spring AI | Proposed | Control of grounding, citation validation, streaming; minimal dependency churn | If maintaining many providers becomes costly |
| 12 | **Maven** with wrapper | Proposed | Conventional for Spring Boot teams; no global install required | Team preference for Gradle |
| 13 | **Session cookie + CSRF** (not JWT) | Proposed | Same-origin SPA; simpler, revocable, no tokens in JS | Public API / third-party clients |
| 14 | **AI provider defaults to `none`**; external providers require per-project consent | Proposed | Spec principles 5 and 11 | — |
