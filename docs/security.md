# DurableFlow Security Model

## Authentication & JWT

- `POST /api/v1/auth/login` validates BCrypt password hashes in `users` and issues an HS256 JWT (`sub`, `role`, `namespace`, 1h default TTL).
- The HMAC signing key is read from `DURABLEFLOW_JWT_SECRET` — the server fails fast at startup if it is missing or shorter than 32 bytes.
- On first startup with an empty `users` table, an `ADMIN` user is seeded from `DURABLEFLOW_ADMIN_USER` and `DURABLEFLOW_ADMIN_PASSWORD`.
- Login is rate-limited per `IP + username` (5 failed attempts/minute -> `429 Too Many Requests`).

## RBAC Roles

| Role | Allowed Operations |
| --- | --- |
| `VIEWER` | Read definitions, executions, history, graph, SSE streams, DLQ, cluster stats, replay-check. |
| `OPERATOR` | Everything `VIEWER` can do, plus start executions, send signals, cancel executions, replay DLQ tasks. |
| `ADMIN` | Everything `OPERATOR` can do, plus register definitions and manage namespaces, users, and worker API keys (`/api/v1/admin/**`). |

## Multi-Tenant Namespace Isolation

- Every `workflow_definitions`, `executions`, `tasks`, `durable_timers`, `workflow_signals`, and `dead_letter_tasks` row is scoped to a `namespace`.
- Every REST endpoint extracts `caller.namespace()` from the validated JWT and rejects cross-namespace access with `404 Not Found`.

## Worker gRPC API Keys

- Workers authenticate via `authorization: Bearer <key>` gRPC metadata.
- Only SHA-256 hashes of keys are stored in `worker_api_keys`.
- `WorkerApiKeyInterceptor` validates the key and binds its namespace into the gRPC `Context`; `GrpcWorkerService` rejects cross-namespace polling or task completion with `PERMISSION_DENIED`.

## What Is Not Protected (Out of Scope)

- Actuator `/actuator/health` and `/actuator/prometheus` are intentionally unauthenticated on the dedicated management port (`8081`).
- TLS termination is expected at the reverse proxy / Kubernetes Ingress layer.
