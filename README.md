# DurableFlow

[![CI](https://github.com/ayushi-jha1102/DurableFlow/actions/workflows/ci.yml/badge.svg)](https://github.com/ayushi-jha1102/DurableFlow/actions/workflows/ci.yml)

DurableFlow is a distributed, event-sourced workflow orchestration engine written in Java 21. Workflows are modeled as directed acyclic graphs (DAGs) of activities whose execution state is reconstructed deterministically by replaying an append-only event history stored in PostgreSQL, while external workers poll for tasks over gRPC and execute activities reliably.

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
