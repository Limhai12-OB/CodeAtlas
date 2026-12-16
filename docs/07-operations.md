# Operations

## Deploy (production overlay)
```bash
cp .env.example .env     # set CODEATLAS_DB_PASSWORD (required), review the rest
mkdir -p deploy/tls      # put fullchain.pem and privkey.pem here (or set CODEATLAS_TLS_DIR)
docker compose -f compose.yaml -f compose.prod.yaml up -d --build
```
The overlay (`compose.prod.yaml`) serves HTTPS from the nginx container (HTTP redirects to HTTPS, HSTS), forces
secure cookies, turns API docs off, keeps the database unpublished, makes the web container read-only, adds restart
policies and a memory limit for the app (`CODEATLAS_APP_MEMORY`, default 4g). Verified end to end on 2026-11-28 with a
self-signed certificate.

- **Ports**: `CODEATLAS_HTTP_PORT` (80) and `CODEATLAS_HTTPS_PORT` (443). The HTTP redirect assumes HTTPS on 443.
- **Another proxy in front** (load balancer, Caddy, Traefik): keep the local `compose.yaml` port mapping, terminate TLS
  there, set `CODEATLAS_SECURE_COOKIES=true`, and configure nginx `real_ip_*` so the client address survives (the
  shipped config overwrites `X-Forwarded-For` because it assumes it is the edge).
- **Accounts**: registration is open by default (`CODEATLAS_REGISTRATION_ENABLED`). Create the accounts you need, then
  set it to `false` and restart the app.
- **AI**: off by default; see the README. Local Ollama keeps all source on your infrastructure.

## Backup and restore
Everything durable is in PostgreSQL (`pgdata` volume): accounts, projects, snapshots, stored sources, the code
graph, chunks, embeddings and chat history. The `appdata` volume holds only uploads and per-analysis workspaces
(ephemeral); the `ollama` volume holds models you can pull again.

```bash
# Backup (consistent, online; custom format)
docker compose exec -T postgres pg_dump -U codeatlas -d codeatlas -Fc > codeatlas-$(date +%F).dump

# Restore into an empty database (stop the app first)
docker compose stop app
docker compose exec -T postgres dropdb -U codeatlas codeatlas
docker compose exec -T postgres createdb -U codeatlas codeatlas
docker compose exec -T postgres pg_restore -U codeatlas -d codeatlas --no-owner < codeatlas-2026-11-28.dump
docker compose start app
```
Verified on 2026-11-28: a 16 MB dump of the development database (10 snapshots, 67k edges, 23k chunks with
embeddings) restored into a fresh pgvector container with identical row counts and schema version.
Keep backups off the host, and encrypt them: they contain the analysed source code.

## Upgrades
1. Back up (above).
2. `git pull`, then `docker compose ... up -d --build`.
3. Flyway migrates the schema on startup (`flyway_schema_history`); the app does not start if a migration fails, and
   the backup is the rollback. Stored analysis results stay valid; assistant chunks rebuild themselves when their
   format changes.

## Monitoring
- Health: `GET /actuator/health` inside the Docker network (liveness/readiness probes enabled). It is not exposed by
  the production nginx.
- Logs: `docker compose logs app` (analysis timings, chunk/index builds, refused redirects, failed detectors).
- Sizing seen in testing: mybatis-3 (1,400 files) analyses in ~10 s and holds ~4 MB of graph cache; 8 snapshots are
  cached in memory by default. Give the app at least 2 GB; 4 GB for repositories of several thousand files.

## Security settings to review
See `docs/06-security.md`. In short: set a strong `CODEATLAS_DB_PASSWORD`, serve over HTTPS, close registration
after creating accounts, keep `CODEATLAS_LOCAL_ROOTS` empty unless needed, and mark external AI providers with
`CODEATLAS_AI_EXTERNAL=true`. Leave `CODEATLAS_TESTING_TARGETS` empty unless you want endpoint tests, and then list
only test environments you control: every signed-in user can send requests (and, with confirmation, write requests)
to every listed target.

## Endpoint tests
Users run their application themselves; CodeAtlas sends requests to it. Set `CODEATLAS_TESTING_TARGETS` to a
comma-separated list of base URLs, e.g. `http://host.docker.internal:8080` for an app on the Docker host
(the compose file maps that name) or `https://staging.internal.example/api`. An invalid entry stops the app at start.
Limits are under `codeatlas.testing` in `application.yml` (timeouts, endpoints per run, concurrency, response size).
A test runs in the app process that started it; if that process stops, another marks the run failed within about four minutes.
