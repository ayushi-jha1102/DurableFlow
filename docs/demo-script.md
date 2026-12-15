# DurableFlow 3-Minute Demo Script

This walkthrough demonstrates DurableFlow end-to-end using `./demo.sh`.

## 0:00 – 0:30 | Launch & Seed the Stack
Run:
```bash
./demo.sh
```
This boots PostgreSQL 16, `durableflow-server` (REST `:8080`, Actuator `:8081`, gRPC `:9090`), a worker, and the React dashboard (`:3000`) with offline `fake` AI mode active if `DURABLEFLOW_AI_API_KEY` is unset, and starts two `demo-order-fulfilment` executions.

## 0:30 – 1:10 | Live Dashboard & Real-Time SSE DAG
1. Open `http://localhost:3000` and log in with `admin` / `admin-pass-123`.
2. Click one of the seeded `demo-order-fulfilment` executions.
3. Point out the React Flow DAG (`reserve` -> `charge` -> `ship`), per-node timing/attempt counts, and the live SSE event timeline backed by PostgreSQL `LISTEN/NOTIFY` and `Decider` replay.

## 1:10 – 1:50 | Fault Recovery & Effectively-Once Execution
1. Kill the worker container mid-flight or trigger a chaos smoke run:
   ```bash
   docker kill durableflow-chaos-worker && docker compose --profile chaos up -d chaos-worker
   ```
2. Explain how `LeaseReclaimer` detects expired leases, records `ActivityTimedOut`/`ActivityReclaimed`, re-enqueues the task, and how `EffectLedger` proves `applied_effects == 1` even on retries.

## 1:50 – 2:30 | Natural-Language DAG Generation
1. Open **Create from text** in the dashboard.
2. Enter `"Reserve inventory, then charge payment and notify customer in parallel"` and click **Generate**.
3. Show the JSON Schema + `DefinitionValidator` status badge, the read-only DAG preview, and note that nothing is registered until the operator explicitly clicks **Confirm and register**.

## 2:30 – 3:00 | Redacted Failure Explanation & Observability
1. On a `FAILED` execution, click **Explain failure**.
2. Highlight the root-cause summary, category/confidence badges, clickable `eventSequence` evidence links, and the redaction notice confirming `Redactor` masked PII/secrets before any model call.
3. Show `http://localhost:8081/actuator/prometheus` for live Micrometer metrics and mention OTLP distributed tracing via `DURABLEFLOW_OTEL_ENDPOINT`.
