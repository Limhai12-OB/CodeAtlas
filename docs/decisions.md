# Architecture Decision Log

Short-form ADRs. Status: `Proposed` → `Accepted` → (`Superseded by #n`).

| # | Decision | Status | Rationale | Revisit when |
|---|---|---|---|---|
| 1 | **Modular monolith** with `api`/`worker` roles from one jar | Accepted | One team; boundaries enforced by ArchUnit; worker role gives isolation for heavy/untrusted work without distributed-system cost | Analysis load needs independent scaling beyond a 2nd container |
| 2 | **Analysis engine is a framework-free Java library** with `LanguageAnalyzer` / `FrameworkDetector` SPIs | Accepted | Testable with fixtures alone; reusable as CLI/CI later; new languages plug in | — |
| 3 | **JavaParser + JavaSymbolSolver** for Java (not Tree-sitter) | Accepted | Need type and method resolution, not just syntax; pure JVM. Tree-sitter remains the likely choice for TS/Python analyzers | Resolution perf unacceptable on large repos (R2) |
| 4 | **Never execute repository code or builds**; no classpath resolution | Accepted | Security principle; consequence: library types are `EXTERNAL`/`INFERRED` | Possibly an opt-in sandboxed dependency resolver later |
| 5 | **Postgres `SKIP LOCKED` job queue** behind `AnalysisJobQueue` port; no RabbitMQ in MVP | Accepted | Spec says "when needed"; transactional with snapshot state; less infrastructure | Multiple worker hosts with high job rates or cross-service events |
| 6 | **GitHub import via tarball API**, not `git clone` | Accepted | No hooks/submodules/LFS surprises; size check before download; exact commit SHA. History is not needed until the time-machine feature | Commit-comparison features (then JGit, bare fetch, no checkout hooks) |
| 7 | **Analysed sources stored in Postgres** (gzip) | Accepted | Uniform access control and lifecycle; workspace stays ephemeral | Storage growth → object storage |
| 8 | **Spring stereotypes are roles on type nodes**, not node kinds | Accepted | Orthogonal filters; a type keeps one kind | — |
| 9 | **Stable `node_key`** per node, independent of DB IDs | Accepted | Enables snapshot diffing, impact analysis and the time machine later at no MVP cost | — |
| 10 | **Server-side hierarchical projection** over an in-memory immutable snapshot cache | Accepted | Keeps the browser light; O(edges) projections; immutability means no invalidation | Repos beyond ~50k types |
| 11 | **Thin in-house AI provider interfaces** (+ Ollama REST), not Spring AI | Accepted | Control of grounding, citation validation, streaming; minimal dependency churn | If maintaining many providers becomes costly |
| 12 | **Maven** with wrapper | Accepted | Conventional for Spring Boot teams; no global install required | Team preference for Gradle |
| 13 | **Session cookie + CSRF** (not JWT) | Accepted | Same-origin SPA; simpler, revocable, no tokens in JS | Public API / third-party clients |
| 14 | **AI provider defaults to `none`**; external providers require per-project consent | Accepted | Spec principles 5 and 11 | — |
| 15 | **bcrypt via Spring's `DelegatingPasswordEncoder`** (not Argon2id yet) | Accepted | No extra crypto dependency (Argon2 needs BouncyCastle); stored hashes carry an `{id}` prefix, so they can be upgraded transparently later | Security review (M9) |
| 16 | **Migrations per milestone**: `V1` holds identity + projects only. Snapshot/graph/AI tables land with the milestone that uses them | Accepted | No unused schema; each migration is reviewed alongside the code that needs it | — |
| 17 | **OpenAPI contract exported by a backend test** into `frontend/src/api/openapi.json`; TS types generated from it; CI fails on drift. Response records are marked fully `required`, nullable fields explicitly | Accepted | Exact, non-optional TS types with no running server needed for codegen | — |
| 18 | **Tomcat in-memory HTTP sessions** for the single `api` instance | Accepted | Simplest option; users are logged out when the app restarts | Running more than one `api` instance → Spring Session JDBC |
| 19 | **`.gitignore` is not applied** during inventory (M2); a fixed list of build/dependency/IDE/VCS directories is excluded instead | Accepted | GitHub tarballs only contain committed files anyway; full gitignore semantics are non-trivial. Stated in every snapshot's limitations | ZIP uploads with lots of ignored content become common |
| 20 | **Archive links are skipped, traversal is fatal**: symlinks/hardlinks/devices in archives are never created (counted, reported); `..`/absolute paths reject the whole archive | Accepted | Real repositories contain harmless symlinks; traversal is only ever malicious | — |
| 21 | **Private GitHub repositories are refused**, even if the optional server token could read them | Accepted | A server-wide token must never give one user access to another's private code. Private repos need per-user OAuth | GitHub OAuth milestone |
| 22 | **SSE progress relayed by polling job rows** (750 ms, subscribed snapshots only, one batched query) instead of LISTEN/NOTIFY | Accepted | Works unchanged when the worker runs in another process; trivial load | Many concurrent viewers |
| 23 | **Worker role via `codeatlas.worker.enabled`** (not Spring profiles); jobs heartbeat every 2 s, stale after 2 min, 30 min wall-clock limit; graceful shutdown fails in-flight runs with a restart message | Accepted | One switch, explicit lifecycle (SmartLifecycle), no silent zombie jobs | Retry/requeue policy needed |
| 24 | **LOCAL sources analysed in place** (read-only, symlinks never followed), re-validated against the allow-list at run time | Accepted | No copy needed for inventory; limitation noted per snapshot | M4 stores sources: copying may then be preferable |
