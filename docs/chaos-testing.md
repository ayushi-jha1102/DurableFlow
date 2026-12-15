# DurableFlow Chaos Testing Guide

`durableflow-chaos` is a seeded, reproducible fault-injection harness that proves DurableFlow never loses a workflow step and never duplicates an external side effect under worker kills, server node kills, database restarts, and network disruptions.

## Fault Model

| Fault | Mechanism | Recovery Target |
| --- | --- | --- |
| `kill-worker` | `docker kill` (or `kubectl delete pod --grace-period=0 --force`) on the worker container, then restarts a replacement. | Lease expiration (`30s`) + tolerance |
| `kill-server` | `docker kill` on a `durableflow-server` container, then restarts it. | `<= 10s` |
| `db-restart` | `docker restart` on the engine PostgreSQL container while workflows are in flight. | Reconnect & resume |
| `network-delay` | Toxiproxy `latency` toxic (`350ms +/- 150ms`) on DB/gRPC traffic, healed via `DELETE`. | Zero lost/duplicate steps |
| `network-partition` | Toxiproxy `timeout` toxic cutting the link temporarily, then healed. | Zero lost/duplicate steps |
| `redis-outage` | `docker stop` / `docker start` on Redis (falls back to DB polling). | Zero lost/duplicate steps |
| `compound` | Combines two or more faults in a single run and heals in reverse order. | All invariants pass |

## Invariants Verified After Every Run

1. **Liveness**: Every started workflow reaches a terminal state (`COMPLETED`, `FAILED`, or `CANCELLED`) within the settle timeout.
2. **No Lost Steps**: Every activity in a `COMPLETED` workflow has exactly one completion/skip event in history.
3. **Effectively-Once Effects**: Every idempotency key in the external `effect_ledger` database has `applied_effects == 1`, even when `body_starts > 1`.
4. **History Integrity**: Sequence numbers are contiguous `1..N`, `WorkflowStarted` is first, exactly one terminal event is last, and `Decider.replay(...)` reproduces the final status.
5. **Timers**: Every `TimerScheduled` has a corresponding `TimerFired` or `TimerCancelled`.
6. **Recovery Bounds**: Server and worker recovery times remain within configured SLAs.

## Running Locally Against Docker Compose

```bash
# 1. Build artifacts
mvn -B package -DskipTests

# 2. Start the chaos compose stack (engine DB, effect_ledger DB, toxiproxy, server, chaos-worker)
docker compose --profile chaos up -d --build

# 3. Run a 20-run smoke suite
java -cp "durableflow-chaos/target/*" io.durableflow.chaos.ChaosCli run \
  --runs 20 --profile smoke --seed 42 --out results/chaos

# 4. Generate the markdown report and summary.json
java -cp "durableflow-chaos/target/*" io.durableflow.chaos.ChaosCli report \
  --in results/chaos --out docs/chaos-report.md
```

## Reproducing a Failing Seed

Every `results/chaos/run-<n>.json` records the exact `seed`, `workload`, and `faultsInjected`. To replay a failing run deterministically:

```bash
java -cp "durableflow-chaos/target/*" io.durableflow.chaos.ChaosCli run \
  --runs 1 --seed <failing-seed> --workloads <workload> --out results/chaos
```
