package io.durableflow.chaos.fault;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Kills a chaos worker container/pod abruptly ({@code SIGKILL}) and starts a replacement on heal.
 */
public final class KillWorkerInjector implements FaultInjector {

    private static final Logger log = LoggerFactory.getLogger(KillWorkerInjector.class);

    @Override
    public String name() {
        return "kill-worker";
    }

    @Override
    public void inject(FaultContext ctx) {
        if (ctx.dryRun()) {
            log.info("[DRY-RUN] Would kill worker {}", ctx.workerContainer());
            return;
        }
        if ("kubernetes".equalsIgnoreCase(ctx.orchestratorMode())) {
            CommandRunner.exec(List.of("kubectl", "delete", "pod", ctx.workerContainer(),
                    "--grace-period=0", "--force"));
        } else {
            CommandRunner.exec(List.of("docker", "kill", ctx.workerContainer()));
        }
    }

    @Override
    public void heal(FaultContext ctx) {
        if (ctx.dryRun()) {
            log.info("[DRY-RUN] Would start replacement worker {}", ctx.workerContainer());
            return;
        }
        if (!"kubernetes".equalsIgnoreCase(ctx.orchestratorMode())) {
            CommandRunner.exec(List.of("docker", "start", ctx.workerContainer()));
        }
    }
}
