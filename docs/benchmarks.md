# DurableFlow Performance Benchmarks

This document describes the DurableFlow benchmark methodology, measured metrics, SLO targets, and exact reproduction commands.

> [!NOTE]
> No unmeasured benchmark numbers are fabricated in this file. Run the reproduction commands below against your target Docker Compose or Kubernetes cluster to populate `results/benchmarks/` and record measured throughput and latency percentiles.

## Benchmark Workloads

| Workload | Shape | Purpose |
| --- | --- | --- |
| `order-fulfilment` | 4-step sequential DAG with retries | Baseline end-to-end execution & PostgreSQL commit latency |
| `data-pipeline` | 50 parallel `chaos-extract` tasks -> `chaos-merge` -> `chaos-finalize` | `SELECT ... FOR UPDATE SKIP LOCKED` fan-out contention & dispatch throughput |
| `approval-flow` | Durable timer + external `SIGNAL` + child workflow | Timer scheduler accuracy and signal resumption latency |
| `mixed-dag` | 6-activity DAG with conditional branching | Decider replay throughput and branch skipping |

## Metrics & SLO Targets

| Metric | Source | Target |
| --- | --- | --- |
| Workflow completion rate | `durableflow_executions_completed_total` | Sustained throughput without queue backlog |
| Schedule-to-dispatch latency (p99) | `GET /api/v1/cluster/stats` / Prometheus | `< 500 ms` under nominal load |
| Server failover recovery | `GET /api/v1/cluster/shards` | `<= 10 s` |
| Worker crash reclamation | `LeaseReclaimer` + `durableflow_tasks_reclaimed_total` | `<= 1 lease interval (30 s) + 5 s` |

## Latest Measured Run

*Pending live cluster benchmark execution.* Run the commands below to generate a timestamped JSON/Markdown report under `results/benchmarks/`.

## Reproduction Commands

```bash
# 1. Start the full stack
./demo.sh

# 2. Run the 50-parallel fan-out and mixed-DAG load via durableflow-chaos
mvn -B package -DskipTests
java -cp "durableflow-chaos/target/*" io.durableflow.chaos.ChaosCli run \
  --runs 20 --workloads data-pipeline,order-fulfilment --faults none --seed 42 \
  --out results/benchmarks

# 3. Inspect live cluster throughput and p99 schedule-to-dispatch latency
curl -s -H "Authorization: Bearer <TOKEN>" http://localhost:8080/api/v1/cluster/stats
```
