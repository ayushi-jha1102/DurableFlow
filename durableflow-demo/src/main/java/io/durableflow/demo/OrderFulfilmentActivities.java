package io.durableflow.demo;

import com.fasterxml.jackson.databind.JsonNode;
import io.durableflow.worker.Activity;
import io.durableflow.worker.ActivityContext;
import io.durableflow.worker.ActivityRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Objects;

/**
 * Activity implementations for the {@code order-fulfilment} demo workflow.
 */
public final class OrderFulfilmentActivities {

    private static final Logger log = LoggerFactory.getLogger(OrderFulfilmentActivities.class);

    private final FakePaymentService paymentService;

    public OrderFulfilmentActivities(FakePaymentService paymentService) {
        this.paymentService = Objects.requireNonNull(paymentService, "paymentService must not be null");
    }

    /**
     * Registers all four order-fulfilment activities into an {@link ActivityRegistry}.
     *
     * @return populated registry
     */
    public ActivityRegistry toRegistry() {
        return new ActivityRegistry().registerAnnotated(this);
    }

    @Activity("reserve-stock")
    public Map<String, Object> reserveStock(ActivityContext ctx) {
        String orderId = textOrDefault(ctx.input(), "orderId", "unknown-order");
        String sku = textOrDefault(ctx.input(), "sku", "SKU-DEFAULT");
        log.info("[{}] Reserving stock for order={} sku={}", ctx.executionId(), orderId, sku);
        return Map.of("orderId", orderId, "sku", sku, "reserved", true);
    }

    @Activity("charge-payment")
    public FakePaymentService.ChargeReceipt chargePayment(ActivityContext ctx) {
        long amountCents = ctx.input() != null && ctx.input().has("amountCents")
                ? ctx.input().get("amountCents").asLong()
                : 1999L;
        log.info("[{}] Charging payment amountCents={} key={}", ctx.executionId(), amountCents, ctx.idempotencyKey());
        return paymentService.charge(ctx.idempotencyKey(), amountCents);
    }

    @Activity("ship-order")
    public Map<String, Object> shipOrder(ActivityContext ctx) {
        String orderId = textOrDefault(ctx.input(), "orderId", "unknown-order");
        log.info("[{}] Shipping order={}", ctx.executionId(), orderId);
        return Map.of("orderId", orderId, "trackingNumber", "TRK-" + orderId);
    }

    @Activity("notify-customer")
    public Map<String, Object> notifyCustomer(ActivityContext ctx) {
        String orderId = textOrDefault(ctx.input(), "orderId", "unknown-order");
        log.info("[{}] Notifying customer for order={}", ctx.executionId(), orderId);
        return Map.of("orderId", orderId, "notified", true);
    }

    private static String textOrDefault(JsonNode node, String field, String defaultValue) {
        if (node != null && node.has(field) && !node.get(field).isNull()) {
            return node.get(field).asText();
        }
        return defaultValue;
    }
}
