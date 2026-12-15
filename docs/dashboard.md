# DurableFlow Dashboard

The DurableFlow Dashboard is a Vite + React 18 + TypeScript application in `dashboard/` providing real-time visibility and operator controls over workflow executions, definitions, and cluster health.

## Pages & Roles

| Route | Description | Required Role |
| --- | --- | --- |
| `/login` | Username/password sign-in issuing a 1h HS256 JWT. | Public |
| `/executions` | Live-updating executions table with status multi-select, time range, debounced search, sort, and pagination. | `VIEWER`, `OPERATOR`, `ADMIN` |
| `/executions/:id` | Live React Flow + dagre DAG, node inspector side panel, event timeline, and Signal / Cancel / Retry actions. | `VIEWER` (read), `OPERATOR`/`ADMIN` (actions) |
| `/definitions` | Registered workflow definitions and versions with read-only DAG preview. | `VIEWER`, `OPERATOR`, `ADMIN` |
| `/cluster` | 64-shard grid, node health table, queue depth, and throughput/latency charts. | `VIEWER`, `OPERATOR`, `ADMIN` |

## Live-Update Architecture (PostgreSQL LISTEN/NOTIFY -> SSE)

```mermaid
sequenceDiagram
    participant W as Worker (gRPC)
    participant S1 as Server Node A
    participant PG as PostgreSQL 16
    participant S2 as Server Node B
    participant UI as React Dashboard (SSE)

    W->>S1: CompleteTask(taskId, result)
    S1->>PG: BEGIN; INSERT history_events; SELECT pg_notify('durableflow_events', ...); COMMIT
    PG-->>S2: NOTIFY durableflow_events (after commit)
    S2->>PG: SELECT history_events WHERE execution_id = ...
    S2-->>UI: SSE event: history-event (id: seq)
    UI->>UI: applyEventToGraph() patches DAG node & status
```

## Running Locally Against Compose

```bash
cp .env.example .env
# Edit .env and set DURABLEFLOW_JWT_SECRET (32+ bytes) and DURABLEFLOW_ADMIN_PASSWORD
mvn -B package -DskipTests
docker compose --profile ui up -d --build

# Or run Vite dev server with hot reload:
cd dashboard && npm install && npm run dev
```
