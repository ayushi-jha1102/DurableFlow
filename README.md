# DurableFlow

[![CI](https://github.com/ayushi-jha1102/DurableFlow/actions/workflows/ci.yml/badge.svg)](https://github.com/ayushi-jha1102/DurableFlow/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/ayushi-jha1102/DurableFlow)](https://github.com/ayushi-jha1102/DurableFlow/releases)
[![Java 21](https://img.shields.io/badge/Java-21-orange.svg)](https://openjdk.org/projects/jdk/21/)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

A fault-tolerant, event-sourced distributed workflow orchestration engine built in Java 21, Spring Boot, gRPC, PostgreSQL, and React—featuring deterministic replay, fenced worker leases, durable timers, and schema-validated AI DAG generation.

## One-Command Local Demo

Run the entire stack on a clean machine (PostgreSQL 16, Redis, DurableFlow Server, sample/chaos workers, and the React/TypeScript dashboard) with a single command:

```bash
git clone [https://github.com/ayushi-jha1102/DurableFlow.git](https://github.com/ayushi-jha1102/DurableFlow.git)
cd DurableFlow
./demo.sh
```

- **Offline AI Mode Included:** No API key is required to run the demo. When `DURABLEFLOW_AI_API_KEY` is unset, DurableFlow automatically uses its deterministic `fake` AI provider so natural-language DAG generation and failure analysis work out of the box.
- **Local Demo Endpoints (when `./demo.sh` is running):**
  - React Dashboard: `http://localhost:3000`
  - REST API & SSE Stream: `http://localhost:8080/api/v1`
  - Worker gRPC Endpoint: `localhost:9090`
- **3-Minute Guided Walkthrough:** [`docs/demo-script.md`](docs/demo-script.md)



## System Architecture

```text
+-----------------------------------+          +----------------------------------------+
| React + XYFlow Dashboard (:3000)  |          |         AI Eval CLI & SDKs             |
+-----------------+-----------------+          +-------------------+--------------------+
                  | REST + JWT / SSE                               | REST / gRPC
                  v                                                v
+---------------------------------------------------------------------------------------+
|                       DurableFlow Server — Spring Boot (:8080)                        |
+-------------------+----------------------------------------------+--------------------+
                    |                                              ^
                    v                                              | LISTEN / NOTIFY
+---------------------------------------+         +----------------+--------------------+
|  Deterministic Replay Engine          | <-----> |  PostgreSQL 16                      |
|  (Sharded Event Loop + Leases)        |         |  (Events, Leases, Timers, Outbox)   |
+-------------------+-------------------+         +-------------------------------------+
                    |
                    +---------------------------> +-------------------------------------+
                    |                             |  Redis (State Cache & Rate Limits)  |
                    |                             +-------------------------------------+
                    |
                    +--- Redacted Context ------> +-------------------------------------+
                    |                             |  LLM Provider (OpenAI/Anthropic/Fake)|
                    |                             +-------------------------------------+
                    |
                    v gRPC + W3C traceparent (:9090)
+---------------------------------------------------------------------------------------+
|                        External Workers (Java Worker SDK)                             |
+---------------------------------------------------------------------------------------+
```

## How It Works

### 1. Event Sourcing & Deterministic Replay
Every workflow transition (`WorkflowStarted`, `ActivityScheduled`, `ActivityCompleted`, `ActivityFailed`, `TimerFired`, `SignalReceived`) is appended to an immutable history log in PostgreSQL. Instead of mutating opaque state blobs, workers and engine nodes reconstruct execution state deterministically by replaying ordered events—making crash recovery exact and auditable.

### 2. Fenced Worker Leasing
External workers poll for tasks over gRPC (`WorkerService`). When a task is dispatched, the engine issues a time-bounded lease paired with a monotonically increasing **fencing token** (`attempt` / `leaseEpoch`). If a worker stalls under GC pause or network partition and its lease expires, another worker reclaims the task with a higher fencing token, and any late completion from the zombie worker is rejected.

### 3. Retries, Dead-Letter Queues & Compensation
Each activity node configures bounded retry policies (max attempts, exponential backoff, jitter, and non-retryable error classes). Tasks that exhaust retries transition to a dead-letter state and trigger saga-style compensation steps where configured.

### 4. Durable Timers & External Signals
Sleep steps and activity timeouts are persisted in PostgreSQL rather than held in JVM memory. A sharded timer poller claims due timers with `FOR UPDATE SKIP LOCKED` and appends `TimerFired` events on schedule—surviving server restarts without losing wakeups. External systems can inject asynchronous events (`SignalReceived`) with idempotency keys to unblock waiting workflows.

### 5. Safe AI DAG Generation & Failure Analysis
- **Natural-Language to DAG:** Translates user prompts into workflow definitions validated against both JSON Schema and semantic graph checks (acyclic structure, registered activity types, valid retry bounds), with a single automated repair pass before human approval.
- **Redacted Failure Triage:** Strips PII, credentials, and high-entropy secrets (`[REDACTED:SECRET]`) before sending execution timelines and stack traces to an LLM for structured root-cause diagnosis.

## Design Decisions & Trade-Offs

| Decision | Choice | Why & Trade-Off |
| :--- | :--- | :--- |
| **State Model** | Event Sourcing + Replay | Guarantees exact crash recovery, auditability, and time-travel debugging in the UI, at the cost of snapshot/replay overhead on long histories (mitigated via Redis state caching). |
| **Queue & Storage** | PostgreSQL (`FOR UPDATE SKIP LOCKED` + Transactional Outbox) | Keeps workflow history, task queues, leases, timers, and outbox events inside a single ACID boundary—eliminating dual-write drift between a DB and a separate broker, trading raw broker peak throughput for transactional correctness. |
| **Delivery Semantics** | At-Least-Once + Idempotency Keys & Fencing Tokens | Distributed networks cannot guarantee exactly-once execution without heavy 2PC; combining at-least-once dispatch with fencing tokens and activity idempotency keys prevents duplicate side effects cleanly. |
| **Cross-Node Live UI** | PostgreSQL `LISTEN / NOTIFY` + SSE | Delivers sub-second timeline updates across multi-node API servers without introducing Kafka/RabbitMQ solely for UI fan-out. |

## Verification, Benchmarks & Reports

All core engine invariants, chaos fault-injection scenarios, throughput benchmarks, and AI evaluation harnesses are reproducible directly from this repository:

| Capability / Claim | Automated Verification | Report / Artifact |
| :--- | :--- | :--- |
| **Deterministic Replay, Leasing & Timers** | Unit & Testcontainers integration suites (`durableflow-engine`, `durableflow-server`) | `mvn -B checkstyle:check verify` |
| **Throughput & Latency Benchmarks** | Load harness (`durableflow-demo` / benchmark runner) | [`docs/benchmarks.md`](docs/benchmarks.md) |
| **Crash, Partition & Lease-Expiry Recovery** | Automated chaos fault-injection suite (`durableflow-chaos`) | [`docs/chaos-report.md`](docs/chaos-report.md) |
| **Multi-Tenancy, RBAC & Cross-Node SSE** | Security & SSE integration tests (`durableflow-server`, `dashboard/e2e`) | `cd dashboard && npm test` |
| **AI DAG Generation (200 Prompts) & Failure Triage (30 Scenarios)** | `durableflow-ai-eval` CLI (`--provider fake` in CI; OpenAI/Anthropic supported) | [`docs/ai-features.md`](docs/ai-features.md) · [`docs/ai-evaluation.md`](docs/ai-evaluation.md) |
| **Distributed Tracing (REST, gRPC, Engine, SDK)** | `TracingConfigTest`, `TracePropagationTest` (OpenTelemetry / W3C `traceparent`) | [`docs/demo-script.md`](docs/demo-script.md) |

## Repository Structure

```text
DurableFlow/
├── durableflow-model/        # Domain models, workflow DAG definitions, validation
├── durableflow-proto/        # gRPC & Protobuf contracts (WorkerService, PollRequest)
├── durableflow-engine/       # Event-sourced replay engine, leases, timers, sharding, tracing
├── durableflow-server/       # Spring Boot REST/gRPC APIs, JWT/RBAC, SSE, outbox
├── durableflow-worker-sdk/   # Java worker runtime, polling loop, heartbeat & fencing client
├── durableflow-ai/           # Prompt builder, PII/secret redactor, DAG repair & failure analyzer
├── durableflow-ai-eval/      # CLI benchmark harness (200 generation prompts + 30 fault cases)
├── durableflow-chaos/        # Automated fault-injection & recovery test harness
├── durableflow-demo/         # Sample workflows & load generator
├── dashboard/                # React + TypeScript + XYFlow DAG editor & live execution UI
├── docs/                     # Architecture, AI evaluation, benchmarks, chaos & demo guides
└── demo.sh                   # One-command Docker Compose local stack launcher
```
