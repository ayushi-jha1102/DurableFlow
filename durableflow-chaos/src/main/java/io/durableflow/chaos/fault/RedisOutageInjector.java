package io.durableflow.chaos.fault;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Stops Redis temporarily so the cluster falls back to PostgreSQL polling, then restarts Redis on heal.
 */
public final class RedisOutageInjector implements FaultInjector {

    private static final Logger log = LoggerFactory.getLogger(RedisOutageInjector.class);

    @Override
    public String name() {
        return "redis-outage";
    }

    @Override
    public void inject(FaultContext ctx) {
        if (ctx.dryRun()) {
            log.info("[DRY-RUN] Would stop Redis container {}", ctx.redisContainer());
            return;
        }
        CommandRunner.exec(List.of("docker", "stop", ctx.redisContainer()));
    }

    @Override
    public void heal(FaultContext ctx) {
        if (ctx.dryRun()) {
            log.info("[DRY-RUN] Would start Redis container {}", ctx.redisContainer());
            return;
        }
        CommandRunner.exec(List.of("docker", "start", ctx.redisContainer()));
    }
}
