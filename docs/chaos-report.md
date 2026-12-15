# DurableFlow Chaos Engineering Report

This report summarizes the chaos verification harness (`durableflow-chaos`), the 6 invariants checked after every run, and the exact commands to reproduce and regenerate this report from live cluster runs.

> [!NOTE]
> This template is overwritten automatically by `ChaosCli report --in results/chaos --out docs/chaos-report.md` after executing a live `ChaosCli run` campaign. No unmeasured fault-run counts are invented here.

## Verified Invariants

Every chaos run asserts all 6 invariants and fails loudly with the offending `executionId`:

1. **Liveness**: Every started workflow reaches a terminal state (`COMPLETED`, `FAILED`, or `CANCELLED`) within the settle timeout.
2. **No Lost Steps**: Every activity in a `COMPLETED` workflow has exactly one `ActivityCompleted` or `ActivitySkipped` event in PostgreSQL history.
3. **Effectively-Once Effects**: Every idempotency key in the separate `effect_ledger` PostgreSQL database records `applied_effects == 1`, even when `body_starts > 1`.
4. **History Integrity**: Sequence numbers are contiguous `1..N` with no duplicates, `WorkflowStarted` is sequence `1`, a single terminal event ends history, and `Decider` replay reproduces the final status.
5. **Durable Timers**: Every `TimerScheduled` fires (`TimerFired`) or is explicitly cancelled (`TimerCancelled`) after fault recovery.
6. **Recovery Bounds**: Server shard takeover completes within `10 s` and killed worker tasks are reclaimed within one lease interval (`30 s`) plus tolerance.

## Fault Matrix Covered

- `kill-worker`: `docker kill` on worker container + replacement start
- `kill-server`: `docker kill` on server container
- `db-restart`: `docker restart` on engine PostgreSQL container during active load
- `network-delay`: Toxiproxy `latency` toxic (`350ms +/- 150ms`) on DB/gRPC links
- `network-partition`: Toxiproxy `timeout` toxic followed by link heal
- `redis-outage`: Redis container stop/start verifying PostgreSQL polling fallback
- `compound`: Multi-fault combinations healed in reverse order

## Latest Campaign Summary

*Pending live cluster chaos campaign.* Run the reproduction commands below to execute the seeded suite and overwrite this file with measured run tables.

## Reproduction Commands

```bash
# 1. Start the chaos Docker Compose stack
export DURABLEFLOW_JWT_SECRET="durableflow-local-demo-jwt-secret-key-32bytes"
export DURABLEFLOW_ADMIN_PASSWORD="admin-pass-123"
docker compose --profile chaos up -d --build

# 2. Run the 20-run CI smoke suite (or 500-run full campaign)
java -cp "durableflow-chaos/target/*" io.durableflow.chaos.ChaosCli run \
  --runs 20 --profile smoke --seed 42 --out results/chaos

# 3. Regenerate docs/chaos-report.md from results/chaos/
java -cp "durableflow-chaos/target/*" io.durableflow.chaos.ChaosCli report \
  --in results/chaos --out docs/chaos-report.md
```
