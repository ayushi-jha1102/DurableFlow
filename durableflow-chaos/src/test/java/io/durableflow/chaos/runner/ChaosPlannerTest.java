package io.durableflow.chaos.runner;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChaosPlannerTest {

    @Test
    void sameSeedProducesIdenticalFaultPlan() {
        List<String> workloads = List.of("order-fulfilment", "data-pipeline", "approval-flow", "mixed-dag");
        List<String> faults = List.of("kill-worker", "kill-server", "db-restart", "network-delay");

        FaultPlan plan1 = ChaosPlanner.planRun(3, 42L, workloads, faults, 10);
        FaultPlan plan2 = ChaosPlanner.planRun(3, 42L, workloads, faults, 10);
        FaultPlan different = ChaosPlanner.planRun(4, 42L, workloads, faults, 10);

        assertThat(plan1).isEqualTo(plan2);
        assertThat(plan1).isNotEqualTo(different);
    }
}
