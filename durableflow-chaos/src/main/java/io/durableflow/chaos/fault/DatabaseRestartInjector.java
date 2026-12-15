package io.durableflow.chaos.fault;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Restarts the engine PostgreSQL instance while workflows are in flight.
 */
public final class DatabaseRestartInjector implements FaultInjector {

    private static final Logger log = LoggerFactory.getLogger(DatabaseRestartInjector.class);

    @Override
    public String name() {
        return "db-restart";
    }

    @Override
    public void inject(FaultContext ctx) {
        if (ctx.dryRun()) {
            log.info("[DRY-RUN] Would restart PostgreSQL container {}", ctx.postgresContainer());
            return;
        }
        if ("kubernetes".equalsIgnoreCase(ctx.orchestratorMode())) {
            CommandRunner.exec(List.of("kubectl", "delete", "pod", ctx.postgresContainer(),
                    "--grace-period=0", "--force"));
        } else {
            CommandRunner.exec(List.of("docker", "restart", ctx.postgresContainer()));
        }
    }

    @Override
    public void heal(FaultContext ctx) {
        if (ctx.dryRun()) {
            log.info("[DRY-RUN] Database restart already self-healed");
        }
    }
}
