# DurableFlow Dashboard

React 18 + TypeScript + Vite operator dashboard for DurableFlow.

## Authentication Trade-off

The access JWT returned by `POST /api/v1/auth/login` is held in memory (`api/client.ts`) and mirrored to `sessionStorage` so page reloads preserve the active tab session without persisting tokens across browser restarts. This trades a small XSS surface (mitigated by strict CSP/escaping and short 1h token TTL) for simplicity over HttpOnly cookies so that `@microsoft/fetch-event-source` can attach `Authorization: Bearer <token>` on SSE streams.

## Local Development

```bash
npm install
npm run dev
```

Vite proxies `/api` to `http://localhost:8080` by default (override with `VITE_API_BASE_URL`).

## Checks

```bash
npm run lint
npm run typecheck
npm test
npm run build
```
