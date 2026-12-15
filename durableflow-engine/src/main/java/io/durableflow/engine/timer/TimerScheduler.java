package io.durableflow.engine.timer;

import io.durableflow.engine.orchestrator.OrchestrationService;
import io.durableflow.engine.tracing.DurableFlowTracing;
import io.opentelemetry.api.trace.SpanKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Background scheduler that polls due {@code durable_timers} and fires them through {@link OrchestrationService}.
 */
@Component
public class TimerScheduler {

    private static final Logger log = LoggerFactory.getLogger(TimerScheduler.class);
    private static final int BATCH_SIZE = 50;

    private final TimerRepository timerRepository;
    private final OrchestrationService orchestrationService;

    public TimerScheduler(TimerRepository timerRepository, OrchestrationService orchestrationService) {
        this.timerRepository = Objects.requireNonNull(timerRepository);
        this.orchestrationService = Objects.requireNonNull(orchestrationService);
    }

    @Scheduled(fixedDelayString = "${durableflow.scheduler.timer-poll-ms:250}")
    public void scheduledPoll() {
        try {
            pollAndFireTimers();
        } catch (Exception e) {
            log.error("Error in scheduled timer poll", e);
        }
    }

    /**
     * Claims all currently due timers and fires them synchronously.
     *
     * @return number of timers fired
     */
    public int pollAndFireTimers() {
        List<DurableTimer> due = timerRepository.claimDueTimers(BATCH_SIZE);
        for (DurableTimer timer : due) {
            DurableFlowTracing.inSpan(
                    "io.durableflow.engine",
                    "durableflow.timer.fire",
                    SpanKind.INTERNAL,
                    Map.of(
                            "durableflow.execution.id", timer.executionId().toString(),
                            "durableflow.activity.id", timer.activityId(),
                            "durableflow.timer.id", timer.timerId().toString()
                    ),
                    () -> {
                        orchestrationService.onTimerFired(timer.executionId(), timer.activityId(), timer.timerId());
                        return null;
                    });
        }
        return due.size();
    }
}
