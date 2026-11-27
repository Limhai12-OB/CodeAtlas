# CodeAtlas frontend

React + TypeScript + Vite, Tailwind CSS v4, shadcn/ui (Radix), TanStack Query, Zustand, React Router.

```bash
npm install
npm run dev        # http://localhost:5173, proxies /api to http://localhost:8080 (override: CODEATLAS_BACKEND_URL)
npm test           # Vitest + Testing Library + MSW
npm run lint && npm run typecheck && npm run build
```

## API client
`src/api/openapi.json` is the backend contract, exported by the backend test `OpenApiContractIT`.
After changing backend endpoints:

```bash
(cd ../backend && ./mvnw -B verify)   # refreshes src/api/openapi.json
npm run gen:api                        # regenerates src/api/schema.d.ts
```

CI fails if either file is stale. `src/api/http.ts` wraps `openapi-fetch` and handles the session CSRF token.

## Layout
```
src/
  app/          routes, providers, query client, shell + project layout, navigation
  api/          generated contract + typed client + query hooks
  features/     auth, projects, settings, placeholder (sections not built yet)
  components/   shared components; ui/ = vendored shadcn primitives
  stores/       Zustand (theme)
  test/         MSW server, render helpers
```
