# CodeAtlas

**See how your codebase actually works.**

CodeAtlas turns Java / Spring Boot repositories into interactive, evidence-backed architecture maps. Every relationship traces back to a line of source. Static analysis comes first, and AI is optional.

> Status: **M9 — hardened MVP.** Import a repository from GitHub (public), a ZIP upload or an allow-listed server folder. CodeAtlas inventories it, parses the Java sources and resolves imports, inheritance, calls and type references with evidence and confidence levels (99.8% of call sites classified on spring-petclinic). Explore the result in an interactive, hierarchical graph (module ▸ package ▸ type ▸ member) with ⌘K search, an inspector showing every relationship's evidence, and the source at the exact line. Spring roles, injection, HTTP endpoints and JPA mappings are detected; the API Explorer shows each endpoint's request flow, and the Dependencies view shows a dependency matrix, cycles and coupling metrics. Rule-based architecture issues (cycles, layer violations, coupling, large classes, field injection) come with evidence that opens the source, and a deterministic architecture report can be downloaded as Markdown. An optional AI assistant (off by default; local Ollama supported) answers questions from retrieved source excerpts with checked file/line citations, and code search works without AI. Endpoint tests (off by default) send a request to every endpoint of an analysis against a running copy of the application and grade each response. See the [roadmap](docs/05-roadmap-and-risks.md).

## Quick start (Docker)
```bash
cp .env.example .env          # set CODEATLAS_DB_PASSWORD
docker compose up --build     # → http://localhost:3000
```
### AI assistant (optional)
AI is off by default; code search works without it. To get answers from local models:
```bash
# Ollama in Docker: set CODEATLAS_AI_PROVIDER=ollama in .env, then
docker compose --profile ai up --build
docker compose exec ollama ollama pull qwen2.5:7b    # and bge-m3 for semantic search
# Or an Ollama already running on the host: also set CODEATLAS_AI_BASE_URL=http://host.docker.internal:11434
```
Source excerpts go only to the configured provider. For a provider outside your control set `CODEATLAS_AI_EXTERNAL=true`; each project then needs AI data sharing allowed in its settings.

### Endpoint tests (optional)
Run your application yourself, then tell CodeAtlas where it may send requests:
```bash
# in .env: an app on this machine, as seen from the CodeAtlas container
CODEATLAS_TESTING_TARGETS=http://host.docker.internal:8080
docker compose up -d
```
Open a project's **Endpoint Tests** tab, pick the target and click **Test Endpoints**. Reads are sent by default; write
requests (POST, PUT, PATCH, DELETE) only when you ask and confirm. An optional auth header is used for that run only
and never stored. Never list production: every signed-in user can test against every listed target.

### Production
`docker compose -f compose.yaml -f compose.prod.yaml up -d --build` serves HTTPS from nginx with secure cookies,
API docs off and the database unpublished. Certificates, backups, upgrades and sizing: [docs/07-operations.md](docs/07-operations.md).
Security controls and their tests: [docs/06-security.md](docs/06-security.md).

## Development
Requirements: JDK 21, Node 24, Docker (for Postgres and Testcontainers).

```bash
docker compose up postgres                         # database on 127.0.0.1:5432
cd backend && ./mvnw -pl codeatlas-app -am spring-boot:run   # API on :8080
cd frontend && npm install && npm run dev          # UI on :5173 (proxies /api)
```
Alternatively, `./mvnw -pl codeatlas-app -am spring-boot:test-run` starts the API against a throwaway Testcontainers Postgres.

| Task | Command |
|---|---|
| Backend tests (unit + integration) | `cd backend && ./mvnw verify` |
| End-to-end smoke test (needs the stack running) | `cd frontend && npm run e2e` (uses installed Chrome; `CODEATLAS_E2E_URL` to target another URL) |
| Real-GitHub acceptance test (network) | `cd backend && ./mvnw verify -Dcodeatlas.acceptance=true -Dit.test=PetclinicAcceptanceIT` |
| Engine benchmark on any checkout | `cd backend && ./mvnw -pl codeatlas-analysis-engine test -Dtest=CorpusBenchmarkTest -Dcodeatlas.corpus=/path/to/repo` |
| Regenerate engine golden files | `cd backend && ./mvnw -pl codeatlas-analysis-engine test -Dtest=GoldenGraphTest -Dgolden.update=true` (review the diff) |
| Frontend checks | `cd frontend && npm run lint && npm run typecheck && npm test` |
| Regenerate API types | `cd frontend && npm run gen:api` (after backend `verify`) |
| API docs (dev) | http://localhost:8080/swagger-ui.html |

## Repository layout
```
CodeAtlas/
  backend/
    pom.xml                        Maven parent (wrapper included)
    codeatlas-analysis-engine/     framework-free Java analysis library
    codeatlas-app/                 Spring Boot app (identity, projects, shared; more modules per milestone)
      src/main/resources/db/migration/   Flyway migrations
    Dockerfile
  frontend/                        React + TS + Vite + Tailwind + shadcn/ui (see frontend/README.md)
    Dockerfile, nginx.conf
  compose.yaml                     postgres (pgvector), app, web, ollama (profile: ai)
  docs/                            design docs
  .github/workflows/ci.yml
```

## Design documents
| Doc | Contents |
|---|---|
| [01 — Technical architecture](docs/01-architecture.md) | System shape, deployment roles, backend modules, frontend structure, security, technology choices |
| [02 — Analysis engine & graph model](docs/02-analysis-engine.md) | Pipeline, resolution strategy, Spring rules, node/edge model, hierarchical projection, engine testing |
| [03 — Database schema](docs/03-database-schema.md) | Proposed DDL and trade-offs |
| [04 — API contracts](docs/04-api.md) | REST + SSE endpoints and payloads |
| [05 — Roadmap & risks](docs/05-roadmap-and-risks.md) | Milestones M0–M9, dependency graph, risk register, progress log |
| [06 — Security checklist](docs/06-security.md) | Threat model, controls and the tests that prove them |
| [07 — Operations](docs/07-operations.md) | Production deployment, TLS, backup/restore, upgrades, monitoring |
| [Decision log](docs/decisions.md) | ADRs |
