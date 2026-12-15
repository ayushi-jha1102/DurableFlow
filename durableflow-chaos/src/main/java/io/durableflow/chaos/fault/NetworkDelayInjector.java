package io.durableflow.chaos.fault;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Injects network latency and jitter via Toxiproxy's HTTP API, then removes the toxic on heal.
 */
public final class NetworkDelayInjector implements FaultInjector {

    private static final Logger log = LoggerFactory.getLogger(NetworkDelayInjector.class);
    private static final String TOXIC_NAME = "chaos_latency";

    @Override
    public String name() {
        return "network-delay";
    }

    @Override
    public void inject(FaultContext ctx) {
        if (ctx.dryRun()) {
            log.info("[DRY-RUN] Would add Toxiproxy latency toxic to proxy {}", ctx.toxiproxyDbProxy());
            return;
        }
        String body = """
                {
                  "name": "%s",
                  "type": "latency",
                  "stream": "downstream",
                  "toxicity": 1.0,
                  "attributes": { "latency": 350, "jitter": 150 }
                }
                """.formatted(TOXIC_NAME);
        send(ctx, "POST", "/proxies/" + ctx.toxiproxyDbProxy() + "/toxics", body);
    }

    @Override
    public void heal(FaultContext ctx) {
        if (ctx.dryRun()) {
            log.info("[DRY-RUN] Would remove Toxiproxy latency toxic from proxy {}", ctx.toxiproxyDbProxy());
            return;
        }
        try {
            send(ctx, "DELETE", "/proxies/" + ctx.toxiproxyDbProxy() + "/toxics/" + TOXIC_NAME, null);
        } catch (Exception e) {
            log.debug("Ignoring cleanup error for toxic {}: {}", TOXIC_NAME, e.getMessage());
        }
    }

    static void send(FaultContext ctx, String method, String path, String jsonBody) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(ctx.toxiproxyUrl() + path))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json");
            if ("POST".equals(method)) {
                builder.POST(HttpRequest.BodyPublishers.ofString(jsonBody));
            } else if ("DELETE".equals(method)) {
                builder.DELETE();
            }
            HttpResponse<String> resp = ctx.httpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400 && !("DELETE".equals(method) && resp.statusCode() == 404)) {
                throw new IllegalStateException("Toxiproxy " + method + " " + path
                        + " returned " + resp.statusCode() + ": " + resp.body());
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Toxiproxy request failed: " + method + " " + path, e);
        }
    }
}
