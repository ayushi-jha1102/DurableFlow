package io.durableflow.engine.taskqueue;

import io.durableflow.engine.orchestrator.OrchestrationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * Background scheduler that reclaims expired {@code RUNNING} task leases after worker crashes or timeouts.
 */
@Component
public class LeaseReclaimer {

    private static final Logger log = LoggerFactory.getLogger(LeaseReclaimer.class);
    private static final int BATCH_SIZE = 50;

    private final TaskQueue taskQueue;
    private final OrchestrationService orchestrationService;

    public LeaseReclaimer(TaskQueue taskQueue, OrchestrationService orchestrationService) {
        this.taskQueue = Objects.requireNonNull(taskQueue);
        this.orchestrationService = Objects.requireNonNull(orchestrationService);
    }

    @Scheduled(fixedDelayString = "${durableflow.scheduler.lease-reclaim-ms:1000}")
    public void reclaimExpiredLeases() {
        List<QueuedTask> expired = taskQueue.claimExpiredTasks(BATCH_SIZE);
        for (QueuedTask task : expired) {
            try {
                orchestrationService.onTaskLeaseExpired(task);
            } catch (Exception e) {
                log.error("Failed to reclaim expired task {} for execution {}", task.id(), task.executionId(), e);
            }
        }
    }
}
