package io.durableflow.aieval.analyze;

import io.durableflow.worker.ActivityContext;
import io.durableflow.worker.ActivityRegistry;
import io.durableflow.worker.NonRetryableException;
import io.durableflow.worker.WorkerRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

/**
 * Worker app executing injected failure scenarios for {@code ai-eval analyze}.
 */
public final class ScenarioWorkerApp {

    private static final Logger log = LoggerFactory.getLogger(ScenarioWorkerApp.class);

    private ScenarioWorkerApp() {
    }

    public static ActivityRegistry buildRegistry() {
        return new ActivityRegistry().register("eval-failure-activity", ScenarioWorkerApp::executeScenario);
    }

    private static Map<String, Object> executeScenario(ActivityContext ctx) throws InterruptedException {
        String injection = ctx.input() != null && ctx.input().has("injection")
                ? ctx.input().get("injection").asText()
                : "unknown";

        switch (injection) {
            case "missing_order_id", "null_customer_id" ->
                    throw new NonRetryableException("NullPointerException: required field is missing");
            case "negative_amount", "invalid_currency", "empty_items", "invalid_email",
                    "invalid_date", "unknown_region" ->
                    throw new NonRetryableException("ValidationException: invalid input for " + injection);
            case "payment_30s_timeout" -> {
                Thread.sleep(30_000L);
                return Map.of("ok", true);
            }
            case "carrier_504", "erp_lock_timeout", "crm_read_timeout", "tax_socket_timeout",
                    "pdf_render_timeout", "warehouse_load_timeout", "sms_timeout" ->
                    throw new RuntimeException("SocketTimeoutException: downstream read timed out (" + injection + ")");
            case "index_out_of_bounds" -> {
                List<String> list = List.of("a");
                return Map.of("item", list.get(5));
            }
            case "divide_by_zero" -> {
                int x = 100 / 0;
                return Map.of("x", x);
            }
            case "illegal_state" -> throw new IllegalStateException("Tax calculator not initialized");
            case "class_cast" -> throw new ClassCastException("Integer cannot be cast to String");
            case "immutable_list_mutation" -> {
                List.of("a").add("b");
                return Map.of();
            }
            case "number_format" -> {
                Integer.parseInt("12.34");
                return Map.of();
            }
            case "assertion_error" -> throw new NonRetryableException("AssertionError: inventory count < 0");
            case "payment_conn_refused", "redis_conn_refused" ->
                    throw new RuntimeException("ConnectException: Connection refused (" + injection + ")");
            case "dns_failure" ->
                    throw new RuntimeException("UnknownHostException: inventory.internal.local");
            case "smtp_503", "s3_503", "idp_unreachable", "broker_ssl_error" ->
                    throw new RuntimeException("503 Service Unavailable: downstream dependency down (" + injection + ")");
            default -> throw new IllegalStateException("Unhandled scenario injection: " + injection);
        }
    }

    public static void main(String[] args) throws InterruptedException {
        String host = System.getenv().getOrDefault("DURABLEFLOW_GRPC_HOST", "localhost");
        int port = Integer.parseInt(System.getenv().getOrDefault("DURABLEFLOW_GRPC_PORT", "9090"));
        String apiKey = System.getenv().getOrDefault("DURABLEFLOW_API_KEY", "");

        WorkerRunner runner = WorkerRunner.builder()
                .host(host)
                .port(port)
                .apiKey(apiKey)
                .workerId("ai-eval-scenario-worker")
                .concurrency(4)
                .registry(buildRegistry())
                .build();
        runner.start();
        log.info("ScenarioWorkerApp connected to {}:{}", host, port);
        runner.awaitTermination();
    }
}
