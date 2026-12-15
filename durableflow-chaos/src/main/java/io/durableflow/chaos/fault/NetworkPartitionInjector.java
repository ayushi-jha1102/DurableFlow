package io.durableflow.chaos.fault;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Cuts the network link between workers and server via Toxiproxy's {@code timeout} toxic, then heals it.
 */
public final class NetworkPartitionInjector implements FaultInjector {

    private static final Logger log = LoggerFactory.getLogger(NetworkPartitionInjector.class);
    private static final String TOXIC_NAME = "chaos_partition";

    @Override
    public String name() {
        return "network-partition";
    }

    @Override
    public void inject(FaultContext ctx) {
        if (ctx.dryRun()) {
            log.info("[DRY-RUN] Would partition proxy {} via Toxiproxy", ctx.toxiproxyGrpcProxy());
            return;
        }
        String body = """
                {
                  "name": "%s",
                  "type": "timeout",
                  "stream": "downstream",
                  "toxicity": 1.0,
                  "attributes": { "timeout": 100 }
                }
                """.formatted(TOXIC_NAME);
        NetworkDelayInjector.send(ctx, "POST", "/proxies/" + ctx.toxiproxyGrpcProxy() + "/toxics", body);
    }

    @Override
    public void heal(FaultContext ctx) {
        if (ctx.dryRun()) {
            log.info("[DRY-RUN] Would heal partition on proxy {}", ctx.toxiproxyGrpcProxy());
            return;
        }
        try {
            NetworkDelayInjector.send(ctx, "DELETE",
                    "/proxies/" + ctx.toxiproxyGrpcProxy() + "/toxics/" + TOXIC_NAME, null);
        } catch (Exception e) {
            log.debug("Ignoring cleanup error for toxic {}: {}", TOXIC_NAME, e.getMessage());
        }
    }
}
