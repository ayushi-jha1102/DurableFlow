# DurableFlow

[![CI](https://github.com/ayushi-jha1102/DurableFlow/actions/workflows/ci.yml/badge.svg)](https://github.com/ayushi-jha1102/DurableFlow/actions/workflows/ci.yml)

DurableFlow is a distributed, event-sourced workflow orchestration engine written in Java 21. Workflows are modeled as directed acyclic graphs (DAGs) of activities whose execution state is reconstructed deterministically by replaying an append-only event history stored in PostgreSQL, while external workers poll for tasks over gRPC and execute activities reliably.

## One-Command Local Demo

```bash
./demo.sh
```

Starts PostgreSQL 16, DurableFlow server (with offline `fake` AI mode when `DURABLEFLOW_AI_API_KEY` is unset), a chaos/demo worker, and the React/TypeScript dashboard on `http://localhost:3000`, then registers and triggers sample workflows automatically. See [docs/demo-script.md](docs/demo-script.md) for a 3-minute walkthrough.

## System Architecture

```mermaid
flowchart LR
    UI["React / TypeScript Dashboard (:3000)"] -->|"REST + JWT + SSE"| API["DurableFlow Server (:8080 / :8081)"]
    API -->|"EventStore / TaskQueue / Timers / pg_notify"| PG[("PostgreSQL 16")]
    API -->|"Optional LLM calls"| AI["durableflow-ai (Anthropic / OpenAI / Fake)"]
    API -->|"OTLP Spans"| OTEL["OpenTelemetry Collector"]
    W["Workers (durableflow-worker-sdk)"] <-->|"gRPC + API Key + W3C traceparent (:9090)"| API
    W -->|"Idempotent Side Effects"| EXT["Downstream Services / EffectLedger"]
```

## Architecture Overview

| Module | Package Root | Responsibility |
| --- | --- | --- |
| `durableflow-model` | `io.durableflow.model` | Pure Java workflow definition model, fluent builder, DAG validator (`DefinitionValidator`), sealed `HistoryEvent` hierarchy, and `EventSerializer`. |
| `durableflow-proto` | `io.durableflow.proto` | `worker.proto` contract and generated gRPC/Protobuf stubs for `WorkerService`. |
| `durableflow-engine` | `io.durableflow.engine` | Flyway PostgreSQL schema (`V1__initial_schema.sql`), optimistic-concurrency `EventStore`, pure deterministic `Decider`, `SELECT ... FOR UPDATE SKIP LOCKED` `TaskQueue`, and `OrchestrationService`. |
| `durableflow-server` | `io.durableflow.server` | Spring Boot 3.3 application exposing the REST API (port `8080`) and embedded gRPC `WorkerService` (port `9090`). |
| `durableflow-worker-sdk` | `io.durableflow.worker` | Java worker library with `@Activity` / functional `ActivityRegistry`, `ActivityContext` (including `idempotencyKey`), and `WorkerRunner` with graceful shutdown. |
| `durableflow-demo` | `io.durableflow.demo` | Order-fulfilment and approval-fulfilment demos, idempotent `FakePaymentService`, worker main class, and Testcontainers E2E tests. |
| `durableflow-chaos` | `io.durableflow.chaos` | Seeded chaos testing CLI, `EffectLedger`, fault injectors, 6-invariant verifier, and markdown/JSON report generator. |
| `durableflow-ai` | `io.durableflow.ai` | Optional AI workflow generation (`generate-workflow.v1`), failure root-cause analysis (`analyze-failure.v1`), `Redactor`, JSON Schema + `DefinitionValidator` pipeline, rate limiting, and circuit breaker. |
| `durableflow-ai-eval` | `io.durableflow.aieval` | Evaluation harness for AI workflow generation (200-prompt dataset) and failure analysis (30 injected failure scenarios, CSV scorer, markdown report). |

## Running Locally

### 1. Start PostgreSQL 16
```bash
docker compose up -d
```

### 2. Build and Run All Tests (Unit + Integration + E2E + JaCoCo)
```bash
mvn verify
```

### 3. Run the Server
```bash
java -jar durableflow-server/target/durableflow-server-0.1.0-SNAPSHOT-exec.jar
```
Environment overrides:
- `DURABLEFLOW_DB_URL` (default `jdbc:postgresql://localhost:5432/durableflow`)
- `DURABLEFLOW_DB_USER` (default `durableflow`)
- `DURABLEFLOW_DB_PASSWORD` (default `durableflow`)
- `DURABLEFLOW_GRPC_PORT` (default `9090`)

### 4. Run the Demo Workers
```bash
mvn -B -DskipTests install -pl durableflow-demo -am
mvn -pl durableflow-demo exec:java -Dexec.mainClass=io.durableflow.demo.OrderFulfilmentWorkerMain
```

### 5. Register & Run a Workflow via `curl`
Or run `./durableflow-demo/run-demo.sh`, or execute manually:

```bash
# Register the order-fulfilment workflow definition
curl -X POST http://localhost:8080/api/v1/definitions \
  -H "Content-Type: application/json" \
  -d @durableflow-demo/src/main/resources/order-fulfilment.json

# Start an execution
curl -X POST http://localhost:8080/api/v1/executions \
  -H "Content-Type: application/json" \
  -d '{"definition":"order-fulfilment","input":{"orderId":"ord-1001","sku":"WIDGET-42","amountCents":4999}}'

# Check execution status & event history
curl http://localhost:8080/api/v1/executions/<executionId>
curl http://localhost:8080/api/v1/executions/<executionId>/history
```

## Workflow JSON Format

```json
{
  "name": "order-fulfilment",
  "version": 1,
  "activities": [
    {
      "id": "reserve-stock",
      "type": "reserve-stock",
      "dependsOn": []
    },
    {
      "id": "charge-payment",
      "type": "charge-payment",
      "dependsOn": ["reserve-stock"],
      "condition": {
        "activityId": "reserve-stock",
        "key": "reserved",
        "operator": "equals",
        "expected": true
      },
      "retryPolicy": {
        "maxAttempts": 3,
        "initialIntervalMs": 500,
        "backoffCoefficient": 2.0,
        "maxIntervalMs": 5000,
        "jitter": 0.1
      },
      "timeouts": {
        "startToCloseMs": 30000,
        "scheduleToCloseMs": 300000
      }
    }
  ]
}
```

## Roadmap

| Phase | Scope | Status |
| --- | --- | --- |
| **Phase 1: Core Engine** | DAG model & validator, event-sourced history in PostgreSQL, optimistic concurrency `EventStore`, deterministic `Decider`, `SKIP LOCKED` `TaskQueue`, REST + gRPC server, Worker SDK, order-fulfilment demo, and Testcontainers E2E suite. | Complete |
| **Phase 2: Reliability & Time** | Worker leases, heartbeats (`WorkerService.Heartbeat`), exponential retry backoff scheduling, durable timers, external signals, child workflows, graceful cancellation, and Prometheus/Actuator metrics. | Complete |
| **Phase 3: Multi-Tenancy & Ops** | Namespace isolation across executions/tasks/timers/signals, dead-letter queue (DLQ) & replay, deterministic replay verification, and embedded Operator Console (`/console`). | Complete |
| **Phase 4: Chaos at Volume & CI** | `durableflow-chaos` CLI, `EffectLedger`, reversible fault injectors, 6-invariant verification, chaos report generator, GitHub Actions CI + Checkstyle + smoke workflow. See [docs/chaos-testing.md](docs/chaos-testing.md) and [docs/chaos-report.md](docs/chaos-report.md). | Complete |
| **Phase 5: Security, Live SSE & Dashboard** | Multi-tenant namespaces, BCrypt users + HS256 JWT RBAC, gRPC worker API keys, `pg_notify` cross-node SSE, `/graph` & `/cluster/stats`, React/TypeScript DAG dashboard, Playwright & live-latency check. See [docs/dashboard.md](docs/dashboard.md) and [docs/security.md](docs/security.md). | Complete |
| **Phase 6: AI Features & Evaluations** | Natural-language workflow generation with single repair attempt & confirmation gate, failure root-cause analysis with pre-model `Redactor` & evidence verification, React dashboard AI panels, and `durableflow-ai-eval` benchmark suite. See [docs/ai-features.md](docs/ai-features.md) and [docs/ai-evaluation.md](docs/ai-evaluation.md). | Complete |
| **Phase 7: Final Polish & Release (`v1.0.0`)** | One-command `./demo.sh`, OpenTelemetry W3C tracing & OTLP export, benchmark/chaos reports, GitHub Actions tag release workflow, traceability matrix, and 3-minute demo script. See [docs/demo-script.md](docs/demo-script.md), [docs/benchmarks.md](docs/benchmarks.md), and [docs/chaos-report.md](docs/chaos-report.md). | Complete |

## Key Engineering Decisions & Trade-Offs

| Decision | Rationale | Trade-Off |
| --- | --- | --- |
| **Append-only PostgreSQL event history + optimistic concurrency** | Single source of truth via `(execution_id, sequence_number)` PK; eliminates dual-write drift between state and history. | Replay cost grows with history length (mitigated by compacting payloads in AI analysis). |
| **`SELECT ... FOR UPDATE SKIP LOCKED` task queue** | Zero external broker dependency for reliable task dispatch, lease reclamation, and DLQ tracking. | Lower peak throughput than Kafka/NATS at extreme scale, simpler operational footprint. |
| **PostgreSQL `LISTEN/NOTIFY` for cross-node SSE** | Fan-out of committed history events across server replicas without introducing a separate pub/sub cluster. | Ephemeral notifications; clients resume gaps cleanly via `Last-Event-ID` DB re-query. |
| **Pure deterministic `Decider` separated from I/O** | Enables exact state reconstruction, non-determinism checks (`replay-check`), and fast unit testing without mocks. | All side effects (timers, signals, child workflows) must flow through explicit `Command`s. |
| **Pre-LLM `Redactor` + human confirmation gate** | Prevents secret/PII leakage to external LLMs and prevents unreviewed AI proposals from registering directly. | Slightly higher operator friction (one explicit click) in exchange for safety. |

## Verification & Traceability Matrix

| Capability / Claim | Automated Verification | Report / Documentation |
| --- | --- | --- |
| Optimistic-concurrency event store | `EventStoreIT` (`durableflow-engine`) | `durableflow-engine/target/failsafe-reports` |
| Deterministic DAG replay & branching | `DeciderTest` (`durableflow-engine`) | `durableflow-engine/target/surefire-reports` |
| `SKIP LOCKED` dispatch & lease reclamation | `TaskQueueIT`, `LeaseReclamationIT` (`durableflow-engine`) | `durableflow-engine/target/failsafe-reports` |
| Durable timers, signals & child workflows | `TimerAndSignalIT`, `ApprovalWorkflowE2EIT` | `durableflow-demo/target/failsafe-reports` |
| Namespace isolation, DLQ & replay check | `NamespaceAndReplayIT`, `DeadLetterAndConsoleIT` | `durableflow-engine/target/failsafe-reports` |
| JWT RBAC, worker API keys & cross-node SSE | `SecurityAndIsolationIT`, `SseCrossNodeIT`, `GraphSearchAndStatsIT` | [docs/security.md](docs/security.md), [docs/dashboard.md](docs/dashboard.md) |
| Chaos invariants & effectively-once effects | `durableflow-chaos` (`ChaosCli`) | [docs/chaos-testing.md](docs/chaos-testing.md), [docs/chaos-report.md](docs/chaos-report.md) |
| AI workflow generation, redaction & failure analysis | `RedactorTest`, `AiEndpointsIT`, `GenerationEvalRunnerTest`, `FailureAnalysisScorerTest` | [docs/ai-features.md](docs/ai-features.md), [docs/ai-evaluation.md](docs/ai-evaluation.md) |
| OpenTelemetry W3C trace propagation | `TracePropagationTest`, `TracingConfigTest` | `durableflow-worker-sdk` / `durableflow-server` |
| End-to-end order fulfilment | `OrderFulfilmentE2EIT` (`durableflow-demo`) | `durableflow-demo/target/failsafe-reports` |
