# CodeAtlas

**See how your codebase actually works.**

CodeAtlas turns Java / Spring Boot repositories into interactive, evidence-backed architecture maps. Every relationship traces back to a line of source. Static analysis comes first, and AI is optional.

> Status: **Phase 1 — architecture & planning.** No application code yet.

## Design documents
| Doc | Contents |
|---|---|
| [01 — Technical architecture](docs/01-architecture.md) | System shape, deployment roles, backend modules, frontend structure, security, technology choices |
| [02 — Analysis engine & graph model](docs/02-analysis-engine.md) | Pipeline, resolution strategy, Spring rules, node/edge model, hierarchical projection, engine testing |
| [03 — Database schema](docs/03-database-schema.md) | Proposed DDL and trade-offs |
| [04 — API contracts](docs/04-api.md) | REST + SSE endpoints and payloads |
| [05 — Roadmap & risks](docs/05-roadmap-and-risks.md) | Milestones M0–M9, dependency graph, risk register, progress log |
| [Decision log](docs/decisions.md) | ADRs |

## Planned repository layout
```
CodeAtlas/
  backend/
    pom.xml                        parent (Maven, wrapper)
    codeatlas-analysis-engine/     framework-free Java analysis library + fixtures
    codeatlas-app/                 Spring Boot app (api + worker roles)
      src/main/resources/db/migration/   Flyway
  frontend/                        React + TS + Vite + Tailwind + shadcn/ui + XYFlow
  infra/
    docker-compose.yml             postgres(pgvector), app, frontend, ollama (profile: ai)
    docker/                        Dockerfiles
  docs/                            design docs (this folder)
  .github/workflows/ci.yml
```
