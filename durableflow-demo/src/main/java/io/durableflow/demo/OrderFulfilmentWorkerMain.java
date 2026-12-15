package io.durableflow.demo;

import io.durableflow.worker.WorkerRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Standalone demo worker process handling {@code reserve-stock}, {@code charge-payment},
 * {@code ship-order}, and {@code notify-customer}.
 */
public final class OrderFulfilmentWorkerMain {

    private static final Logger log = LoggerFactory.getLogger(OrderFulfilmentWorkerMain.class);

    private OrderFulfilmentWorkerMain() {
    }

    public static void main(String[] args) throws InterruptedException {
        String host = System.getenv().getOrDefault("DURABLEFLOW_GRPC_HOST", "localhost");
        int port = Integer.parseInt(System.getenv().getOrDefault("DURABLEFLOW_GRPC_PORT", "9090"));
        String apiKey = System.getenv().getOrDefault("DURABLEFLOW_API_KEY", "");

        FakePaymentService paymentService = new FakePaymentService();
        OrderFulfilmentActivities activities = new OrderFulfilmentActivities(paymentService);

        WorkerRunner runner = WorkerRunner.builder()
                .host(host)
                .port(port)
                .apiKey(apiKey)
                .workerId("order-fulfilment-worker-1")
                .concurrency(4)
                .registry(activities.toRegistry())
                .build();

        runner.start();
        log.info("Order fulfilment workers connected to {}:{}", host, port);
        runner.awaitTermination();
    }
}
