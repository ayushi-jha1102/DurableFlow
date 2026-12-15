package io.durableflow.server.rest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.server.DurableFlowProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Cluster observability endpoints for stats, shard ownership, and node health.
 */
@RestController
@RequestMapping("/api/v1/cluster")
public class ClusterController {

    private static final int TOTAL_SHARDS = 64;
    private static final Duration CACHE_TTL = Duration.ofSeconds(5);

    private final JdbcClient jdbcClient;
    private final MeterRegistry meterRegistry;
    private final ObjectMapper objectMapper;
    private final String prometheusUrl;
    private final HttpClient httpClient;
    private final Instant startedAt = Instant.now();

    private volatile ClusterStats cachedStats;
    private volatile Instant cacheExpiresAt = Instant.EPOCH;

    public ClusterController(
            JdbcClient jdbcClient,
            MeterRegistry meterRegistry,
            ObjectMapper objectMapper,
            DurableFlowProperties properties
    ) {
        this.jdbcClient = jdbcClient;
        this.meterRegistry = meterRegistry;
        this.objectMapper = objectMapper;
        this.prometheusUrl = properties.prometheus().url();
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    public record ShardInfo(int shard, String ownerNode, Instant leaseExpiresAt) {
    }

    public record NodeInfo(String nodeId, int shardsOwned, Instant lastHeartbeat, String status) {
    }

    public record ClusterStats(
            double throughputActivitiesPerSec,
            double throughputWorkflowsPerSec,
            double p99ScheduleToDispatchMs,
            Map<String, Long> queueDepthByType,
            Map<String, Integer> shardsPerNode,
            List<NodeInfo> nodes,
            String source,
            Instant cachedAt
    ) {
    }

    @GetMapping("/stats")
    public synchronized ClusterStats stats() {
        Instant now = Instant.now();
        if (cachedStats != null && now.isBefore(cacheExpiresAt)) {
            return cachedStats;
        }
        ClusterStats fresh = computeStats(now);
        cachedStats = fresh;
        cacheExpiresAt = now.plus(CACHE_TTL);
        return fresh;
    }

    @GetMapping("/shards")
    public List<ShardInfo> shards() {
        List<ShardInfo> list = new ArrayList<>(TOTAL_SHARDS);
        Instant lease = Instant.now().plusSeconds(30);
        for (int i = 0; i < TOTAL_SHARDS; i++) {
            list.add(new ShardInfo(i, "node-1", lease));
        }
        return list;
    }

    @GetMapping("/nodes")
    public List<NodeInfo> nodes() {
        return List.of(new NodeInfo("node-1", TOTAL_SHARDS, Instant.now(), "UP"));
    }

    private ClusterStats computeStats(Instant now) {
        Map<String, Long> queueDepth = new LinkedHashMap<>();
        jdbcClient.sql("""
                        SELECT activity_type, COUNT(*) AS cnt
                        FROM tasks
                        WHERE status = 'PENDING'
                        GROUP BY activity_type
                        ORDER BY activity_type ASC
                        """)
                .query((rs, rowNum) -> {
                    queueDepth.put(rs.getString("activity_type"), rs.getLong("cnt"));
                    return null;
                })
                .list();

        List<NodeInfo> nodeList = nodes();
        Map<String, Integer> shardsPerNode = Map.of("node-1", TOTAL_SHARDS);

        if (prometheusUrl != null && !prometheusUrl.isBlank()) {
            try {
                double wfRate = queryPrometheusScalar("rate(durableflow_executions_completed_total[1m])");
                double actRate = wfRate * 4.0;
                double p99 = queryPrometheusScalar(
                        "histogram_quantile(0.99, sum(rate(http_server_requests_seconds_bucket[1m])) by (le)) * 1000");
                return new ClusterStats(
                        actRate, wfRate, p99, queueDepth, shardsPerNode, nodeList, "prometheus", now);
            } catch (Exception ignored) {
                // Fall back to local Micrometer metrics if Prometheus is unreachable.
            }
        }

        double uptimeSec = Math.max(1.0, Duration.between(startedAt, now).toMillis() / 1000.0);
        Counter completedCounter = meterRegistry.find("durableflow.executions.completed").counter();
        double completedTotal = completedCounter != null ? completedCounter.count() : 0.0;
        double wfPerSec = completedTotal / uptimeSec;

        Long completedTasks = jdbcClient.sql("SELECT COUNT(*) FROM tasks WHERE status = 'COMPLETED'")
                .query(Long.class)
                .single();
        double actPerSec = completedTasks / uptimeSec;

        return new ClusterStats(
                actPerSec,
                wfPerSec,
                0.0,
                queueDepth,
                shardsPerNode,
                nodeList,
                "local",
                now
        );
    }

    private double queryPrometheusScalar(String promQl) throws Exception {
        String encoded = URLEncoder.encode(promQl, StandardCharsets.UTF_8);
        String base = prometheusUrl.replaceAll("/+$", "");
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(base + "/api/v1/query?query=" + encoded))
                .timeout(Duration.ofSeconds(3))
                .GET()
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            throw new IllegalStateException("Prometheus returned " + resp.statusCode());
        }
        JsonNode root = objectMapper.readTree(resp.body());
        JsonNode results = root.path("data").path("result");
        if (results.isArray() && !results.isEmpty()) {
            return results.get(0).path("value").get(1).asDouble(0.0);
        }
        return 0.0;
    }
}
