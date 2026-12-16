# Security checklist

> Status: **closed for M9** (2026-11-28). Every item names the control and the evidence that it works.
> Tests run in CI (`./mvnw verify`, `npm test`, Playwright smoke); "verified" items were checked by hand on the
> Docker stack and are described in the M9 report (docs/05-roadmap-and-risks.md §14).

## Threat model in one paragraph
CodeAtlas ingests **untrusted repositories** (archives, GitHub tarballs, local folders) and shows their contents to
signed-in users, optionally sending excerpts to an AI model. The main risks are: a repository attacking the
server (archive tricks, resource exhaustion, code execution), one user reaching another user's data, the server
being used to reach internal hosts (SSRF, including through endpoint tests), account takeover, and repository text manipulating the assistant
(prompt injection) or the browser.

## Checklist

| # | Area | Control | Evidence |
|---|---|---|---|
| S1 | Archive safety | Zip-slip, absolute/drive paths, backslash traversal, links (skipped, never created), device files, duplicate entries, depth/length, entry count, per-entry and total size, compression ratio, corrupt input | `SafeArchiveExtractorTest` (25 tests), `AnalysisFlowIT.hostileArchiveFailsTheAnalysisWithAClearReason` |
| S2 | No code execution | Sources are parsed as text; no builds, annotation processors or git (tarballs, not clones) | Architecture (docs/02); no process execution in the codebase |
| S3 | Resource limits | Upload/download size caps, extraction caps, max files and file size, per-job timeout, bounded worker pool, projection/flow/dependency/issue caps, question length, one answer per user | `IngestionProperties`, `application.yml`; `ArchitectureApiIT` (step and unit limits), `AssistantChatIT.questionsAreValidated` |
| S4 | SSRF (GitHub) | Repository URLs must be `https://github.com/owner/name`; refs validated; redirects followed manually to allow-listed hosts only; `file:` and other schemes refused; server token sent to the API host only; size cap before and during download; private repositories refused | `GitHubRepositoryRefTest`, `GitHubClientSecurityTest` (4), `AnalysisFlowIT.privateRepositoriesAreRefused` |
| S5 | SSRF (AI) | Provider URL is server configuration only (decision #53); http(s) only; redirects not followed | `AiConfiguration`, `OllamaProvider` |
| S6 | Local folders | Disabled unless allow-listed roots are configured; canonical-path check | `AnalysisFlowIT.localDirectoryOutsideAllowedRootsIsRefused` |
| S7 | Authorization | Every operation of the published API refuses another user's ids (404/403) and anonymous callers (401/403); collections are scoped to the caller | `AuthorizationMatrixIT` (driven by the OpenAPI contract, so new endpoints are covered), plus per-feature isolation tests |
| S8 | CSRF | Session-stored token required on every mutation | `AuthorizationMatrixIT.mutationsWithoutCsrfTokenAreRejected`, `AuthFlowIT` |
| S9 | Sessions | HttpOnly, SameSite=Lax, `Secure` in production, id rotated on login, 8 h timeout, logout invalidates | `AuthFlowIT`; production cookie verified through the TLS overlay |
| S10 | Passwords | bcrypt (delegating encoder), 10–128 characters | `SecurityConfig`, `AuthDtos` |
| S11 | Brute force | Failed sign-ins limited per account (10 / 15 min) and per address (50); registrations per address (20 / h); locked accounts refuse even the right password | `LoginThrottleIT` (3) |
| S12 | Client address | nginx overwrites `X-Forwarded-For` (edge proxy), so limits and logs cannot be spoofed | `frontend/nginx.conf`, `deploy/nginx-tls.conf` |
| S13 | Browser hardening | CSP without inline scripts, `frame-ancestors 'none'`, nosniff, referrer and permissions policies on every response; HSTS with TLS | `security-headers.conf`, `deploy/hsts.conf`; verified with curl on the production overlay |
| S14 | Rendering untrusted text | React escaping everywhere; assistant answers use a Markdown subset that never produces links, images or HTML; source shown in CodeMirror as text | `assistant.test.tsx` ("never renders links, images or HTML") |
| S15 | Prompt injection | Sources fenced with a per-request random marker; fixed system rules; suspicious excerpts flagged and announced; citations validated; answers repeating code URLs or mentioning secrets with a suspicious source carry a warning; the model has no tools | `GroundingAndChunkingTest`, `AssistantChatIT.promptInjectionInSourcesStaysDataAndCannotForgeCitations` (scripted compromised model); real-model check (M8/M9 reports) |
| S16 | AI data egress | Provider `none` by default; external providers need per-project consent (chat and semantic index) | `AssistantDisabledIT`, `AssistantChatIT.externalProvidersNeedProjectConsent` |
| S17 | Error disclosure | Problem details with safe messages; generic message for unexpected errors; no stack traces | `ApiExceptionHandler`, `server.error.include-stacktrace: never` |
| S18 | Operational surface | Only health and info exposed (no runtime details), and not reachable from outside in production; API docs off in production; database not published; containers non-root; web read-only | `application.yml`, `compose.prod.yaml`; verified on the production overlay |
| S19 | Secrets | GitHub token server-side only (env), never logged or returned; `.env` and TLS keys git-ignored | grep of log statements; `.gitignore`, `deploy/tls/.gitignore` |
| S21 | SSRF (endpoint tests) | Off unless the operator lists base URLs (`CODEATLAS_TESTING_TARGETS`); users choose one by exact match and never supply a URL; entries must be http(s) without user info, query, fragment or dot segments (startup fails otherwise); the URL is assembled from the target's parts and a percent-encoded path, so repository text cannot change the host; redirects never followed; no proxy | `TargetsTest`, `RequestPlannerTest.theRepositoryCannotChangeTheHostContacted`, `EndpointTestingIT.invalidRequestsAreRefused` |
| S22 | Endpoint-test auth header | Validated (token name, no line breaks, client-controlled headers such as `Host` refused); held only in the memory of the running test; never stored, logged or returned; masked in `toString` | `EndpointTestingIT.writeRunSendsGeneratedBodiesAndTheAuthHeaderWithoutStoringIt` (no row or response contains it), `RequestPlannerTest` |
| S23 | Endpoint-test impact on the target | Reads only by default; writes need an explicit flag and a confirmation dialog; per-request and per-run timeouts, at most 500 endpoints and 4 requests in flight per run, one running test per project, 4 runs per process; at most 1 MB read per response, 2,000 characters kept | `EndpointTestingIT.oneRunPerProjectAndRunsCanBeCancelled`, `testing.test.tsx` ("asks for confirmation before sending write requests"), `application.yml` |
| S20 | Dependencies | `npm audit --omit=dev`: 0 vulnerabilities (2026-11-28); dependencies on current releases | M9 report |

## Not covered (accepted for this version)
- **Login/registration abuse across instances**: throttling is per application instance (in memory). A multi-instance
  deployment needs a shared limiter.
- **Model behaviour**: prompt-injection controls make manipulation visible and contain it, but cannot guarantee a model
  never repeats injected text. Warnings are shown when it does in recognisable ways.
- **Malware in repositories** is not scanned for; sources are never executed or served as files.
- **Endpoint-test targets are trusted**: their DNS is not pinned, so whoever controls the DNS of a listed host can
  point tests elsewhere. List only hosts you control, never production, and never a host shared with untrusted users
  (any signed-in user can test against any listed target). Response excerpts from the target are stored with the
  results and shown to the project's owner.
- **No MFA, no SSO**: local accounts only (GitHub OAuth login from the original plan is not implemented).
- **Server-side Java dependencies** are not scanned by a CVE database in CI (no OWASP dependency-check, whose NVD
  download is heavy); keep Spring Boot on its current release line.
