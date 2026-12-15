package io.durableflow.chaos.worker;

import io.durableflow.chaos.ledger.EffectLedger;
import io.durableflow.chaos.workload.ChaosWorkloads;
import io.durableflow.worker.ActivityContext;
import io.durableflow.worker.ActivityRegistry;
import io.durableflow.worker.WorkerRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Dedicated chaos worker process that executes chaos workload activities, widens crash windows
 * with random jittered sleeps, optionally injects transient failures, and records effects in
 * {@link EffectLedger}.
 */
public final class ChaosWorkerApp {

    private static final Logger log = LoggerFactory.getLogger(ChaosWorkerApp.class);

    private ChaosWorkerApp() {
    }

    /**
     * Builds an {@link ActivityRegistry} for all chaos activity types backed by {@code ledger}.
     */
    public static ActivityRegistry buildRegistry(
            EffectLedger ledger,
            String workerId,
            int minSleepMs,
            int maxSleepMs,
            double failureProbability
    ) {
        Objects.requireNonNull(ledger, "ledger must not be null");
        ActivityRegistry registry = new ActivityRegistry();
        for (String type : ChaosWorkloads.CHAOS_ACTIVITY_TYPES) {
            registry.register(type, ctx -> executeChaosActivity(
                    ledger, workerId, ctx, minSleepMs, maxSleepMs, failureProbability));
        }
        return registry;
    }

    private static Map<String, Object> executeChaosActivity(
            EffectLedger ledger,
            String workerId,
            ActivityContext ctx,
            int minSleepMs,
            int maxSleepMs,
            double failureProbability
    ) throws InterruptedException {
        String key = ctx.idempotencyKey();
        ledger.recordStart(key, ctx.executionId().toString(), ctx.activityId(), workerId);

        int span = Math.max(0, maxSleepMs - minSleepMs);
        int delay = minSleepMs + (span > 0 ? ThreadLocalRandom.current().nextInt(span + 1) : 0);
        if (delay > 0) {
            Thread.sleep(delay);
        }

        if (failureProbability > 0.0 && ThreadLocalRandom.current().nextDouble() < failureProbability) {
            throw new IllegalStateException("Injected chaos activity failure on attempt " + ctx.attempt());
        }

        boolean applied = ledger.recordEffectIfAbsent(key, ctx.executionId().toString(), ctx.activityId());
        return Map.of(
                "activityId", ctx.activityId(),
                "attempt", ctx.attempt(),
                "applied", applied,
                "proceed", true
        );
    }

    public static void main(String[] args) throws InterruptedException {
        String grpcHost = env("DURABLEFLOW_GRPC_HOST", "localhost");
        int grpcPort = Integer.parseInt(env("DURABLEFLOW_GRPC_PORT", "9090"));
        String namespace = env("DURABLEFLOW_NAMESPACE", "default");
        String apiKey = env("DURABLEFLOW_API_KEY", "");
        String workerId = env("CHAOS_WORKER_ID", "chaos-worker-1");
        int concurrency = Integer.parseInt(env("CHAOS_WORKER_CONCURRENCY", "8"));
        int minSleepMs = Integer.parseInt(env("CHAOS_MIN_SLEEP_MS", "50"));
        int maxSleepMs = Integer.parseInt(env("CHAOS_MAX_SLEEP_MS", "200"));
        double failProb = Double.parseDouble(env("CHAOS_FAIL_PROB", "0.05"));

        String ledgerUrl = env("EFFECT_LEDGER_DB_URL", "jdbc:postgresql://localhost:5433/effect_ledger");
        String ledgerUser = env("EFFECT_LEDGER_DB_USER", "durableflow");
        String ledgerPass = env("EFFECT_LEDGER_DB_PASSWORD", "durableflow");

        EffectLedger ledger = new EffectLedger(ledgerUrl, ledgerUser, ledgerPass);
        ledger.ensureSchema();

        ActivityRegistry registry = buildRegistry(ledger, workerId, minSleepMs, maxSleepMs, failProb);
        WorkerRunner runner = WorkerRunner.builder()
                .host(grpcHost)
                .port(grpcPort)
                .namespace(namespace)
                .apiKey(apiKey)
                .workerId(workerId)
                .concurrency(concurrency)
                .heartbeatIntervalMs(5_000L)
                .registry(registry)
                .build();

        runner.start();
        log.info("ChaosWorkerApp '{}' listening on {}:{} (namespace={})", workerId, grpcHost, grpcPort, namespace);
        runner.awaitTermination();
    }

    private static String env(String key, String defaultVal) {
        return System.getenv().getOrDefault(key, defaultVal);
    }
}
