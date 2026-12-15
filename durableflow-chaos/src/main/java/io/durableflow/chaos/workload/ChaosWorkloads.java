package io.durableflow.chaos.workload;

import com.fasterxml.jackson.databind.node.BooleanNode;
import io.durableflow.model.definition.ActivityCondition;
import io.durableflow.model.definition.ConditionOperator;
import io.durableflow.model.definition.RetryPolicy;
import io.durableflow.model.definition.WorkflowDefinition;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Built-in chaos workload definitions exercising sequential retries, 50-way fan-out/join,
 * durable timers + signals, and conditional branching.
 */
public final class ChaosWorkloads {

    public static final Set<String> CHAOS_ACTIVITY_TYPES = Set.of(
            "reserve-stock",
            "charge-payment",
            "ship-order",
            "notify-customer",
            "chaos-extract",
            "chaos-merge",
            "chaos-finalize",
            "chaos-step"
    );

    private static final Map<String, WorkflowDefinition> WORKLOADS = new LinkedHashMap<>();

    static {
        WORKLOADS.put("order-fulfilment", buildOrderFulfilment());
        WORKLOADS.put("data-pipeline", buildDataPipeline());
        WORKLOADS.put("approval-flow", buildApprovalFlow());
        WORKLOADS.put("mixed-dag", buildMixedDag());
    }

    private ChaosWorkloads() {
    }

    public static List<WorkflowDefinition> all() {
        return List.copyOf(WORKLOADS.values());
    }

    public static WorkflowDefinition byName(String name) {
        WorkflowDefinition def = WORKLOADS.get(name);
        if (def == null) {
            throw new IllegalArgumentException("Unknown chaos workload: " + name
                    + " (available: " + WORKLOADS.keySet() + ")");
        }
        return def;
    }

    public static List<String> names() {
        return List.copyOf(WORKLOADS.keySet());
    }

    private static WorkflowDefinition buildOrderFulfilment() {
        RetryPolicy retry = RetryPolicy.builder()
                .maxAttempts(4)
                .initialIntervalMs(200)
                .backoffCoefficient(2.0)
                .maxIntervalMs(2_000)
                .jitter(0.1)
                .build();
        return WorkflowDefinition.builder("chaos-order-fulfilment")
                .activity("reserve-stock", "reserve-stock", a -> a.retryPolicy(retry))
                .activity("charge-payment", "charge-payment", a -> a.dependsOn("reserve-stock").retryPolicy(retry))
                .activity("ship-order", "ship-order", a -> a.dependsOn("charge-payment").retryPolicy(retry))
                .activity("notify-customer", "notify-customer", a -> a.dependsOn("ship-order").retryPolicy(retry))
                .build();
    }

    private static WorkflowDefinition buildDataPipeline() {
        WorkflowDefinition.Builder builder = WorkflowDefinition.builder("chaos-data-pipeline");
        List<String> extractIds = new ArrayList<>(50);
        for (int i = 0; i < 50; i++) {
            String id = "extract-" + i;
            extractIds.add(id);
            builder.activity(id, "chaos-extract", a -> a.retryPolicy(
                    RetryPolicy.builder().maxAttempts(3).initialIntervalMs(150).build()));
        }
        builder.activity("merge-load", "chaos-merge", a -> a
                .dependsOn(extractIds)
                .retryPolicy(RetryPolicy.builder().maxAttempts(3).initialIntervalMs(150).build()));
        return builder.build();
    }

    private static WorkflowDefinition buildApprovalFlow() {
        return WorkflowDefinition.builder("chaos-approval-flow")
                .activity("cool-off", "TIMER", a -> a.delaySeconds(1))
                .activity("approval", "SIGNAL", a -> a
                        .dependsOn("cool-off")
                        .waitForSignal("approved")
                        .delaySeconds(30))
                .activity("finalize", "chaos-finalize", a -> a
                        .dependsOn("approval")
                        .retryPolicy(RetryPolicy.builder().maxAttempts(3).initialIntervalMs(150).build()))
                .build();
    }

    private static WorkflowDefinition buildMixedDag() {
        return WorkflowDefinition.builder("chaos-mixed-dag")
                .activity("step1", "chaos-step")
                .activity("branch-a", "chaos-step", a -> a
                        .dependsOn("step1")
                        .condition(new ActivityCondition("step1", "proceed", ConditionOperator.EQUALS, BooleanNode.TRUE)))
                .activity("branch-b", "chaos-step", a -> a
                        .dependsOn("step1")
                        .condition(new ActivityCondition("step1", "proceed", ConditionOperator.EQUALS, BooleanNode.FALSE)))
                .activity("step4", "chaos-step", a -> a.dependsOn("branch-a", "branch-b"))
                .activity("step5", "chaos-step", a -> a.dependsOn("step4"))
                .activity("step6", "chaos-step", a -> a.dependsOn("step5"))
                .build();
    }
}
