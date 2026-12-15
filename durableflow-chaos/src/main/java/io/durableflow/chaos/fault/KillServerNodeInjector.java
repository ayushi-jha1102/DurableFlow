package io.durableflow.chaos.fault;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Abruptly kills a {@code durableflow-server} node and restarts it on heal.
 */
public final class KillServerNodeInjector implements FaultInjector {

    private static final Logger log = LoggerFactory.getLogger(KillServerNodeInjector.class);

    @Override
    public String name() {
        return "kill-server";
    }

    @Override
    public void inject(FaultContext ctx) {
        if (ctx.dryRun()) {
            log.info("[DRY-RUN] Would kill server node {}", ctx.serverContainer());
            return;
        }
        if ("kubernetes".equalsIgnoreCase(ctx.orchestratorMode())) {
            CommandRunner.exec(List.of("kubectl", "delete", "pod", ctx.serverContainer(),
                    "--grace-period=0", "--force"));
        } else {
            CommandRunner.exec(List.of("docker", "kill", ctx.serverContainer()));
        }
    }

    @Override
    public void heal(FaultContext ctx) {
        if (ctx.dryRun()) {
            log.info("[DRY-RUN] Would restart server node {}", ctx.serverContainer());
            return;
        }
        if (!"kubernetes".equalsIgnoreCase(ctx.orchestratorMode())) {
            CommandRunner.exec(List.of("docker", "start", ctx.serverContainer()));
        }
    }
}
