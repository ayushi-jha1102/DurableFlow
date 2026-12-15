package io.durableflow.demo;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory fake payment gateway that deduplicates charges by idempotency key.
 */
public final class FakePaymentService {

    /**
     * Receipt returned for a processed payment charge.
     *
     * @param chargeId       unique charge identifier
     * @param idempotencyKey idempotency key used for deduplication
     * @param amountCents    charged amount in cents
     * @param status         charge status
     */
    public record ChargeReceipt(String chargeId, String idempotencyKey, long amountCents, String status) {
    }

    private final Map<String, ChargeReceipt> chargesByKey = new ConcurrentHashMap<>();

    /**
     * Charges the specified amount once per idempotency key. Repeated calls with the same key
     * return the original receipt without double-charging.
     *
     * @param idempotencyKey deterministic key (e.g. {@code executionId:activityId})
     * @param amountCents    amount in cents
     * @return charge receipt
     */
    public ChargeReceipt charge(String idempotencyKey, long amountCents) {
        return chargesByKey.computeIfAbsent(idempotencyKey,
                key -> new ChargeReceipt("chg_" + UUID.randomUUID().toString().substring(0, 8),
                        key, amountCents, "PAID"));
    }

    /**
     * Returns the number of distinct charges recorded (useful for verifying idempotency in tests).
     *
     * @return distinct charge count
     */
    public int recordedChargeCount() {
        return chargesByKey.size();
    }
}
