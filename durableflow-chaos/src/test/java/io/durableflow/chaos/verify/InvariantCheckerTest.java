package io.durableflow.chaos.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.durableflow.chaos.ledger.LedgerEntry;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.ActivityCompleted;
import io.durableflow.model.event.ActivityScheduled;
import io.durableflow.model.event.EventSerializer;
import io.durableflow.model.event.StoredEvent;
import io.durableflow.model.event.TimerScheduled;
import io.durableflow.model.event.WorkflowCompleted;
import io.durableflow.model.event.WorkflowStarted;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class InvariantCheckerTest {

    private final ObjectMapper mapper = EventSerializer.createDefaultObjectMapper();

    @Test
    void validHistoryAndLedgerSatisfiesAllInvariants() {
        WorkflowDefinition def = WorkflowDefinition.builder("seq")
                .activity("a1", "t1")
                .build();
        UUID execId = UUID.randomUUID();
        ObjectNode input = mapper.createObjectNode().put("k", "v");
        ObjectNode res = mapper.createObjectNode().put("ok", true);
        Instant now = Instant.now();

        List<StoredEvent> history = List.of(
                new StoredEvent(execId, 1L, now, WorkflowStarted.TYPE, new WorkflowStarted(input)),
                new StoredEvent(execId, 2L, now, ActivityScheduled.TYPE, new ActivityScheduled("a1", "t1", 1, input)),
                new StoredEvent(execId, 3L, now, ActivityCompleted.TYPE, new ActivityCompleted("a1", 1, res)),
                new StoredEvent(execId, 4L, now, WorkflowCompleted.TYPE, new WorkflowCompleted(res))
        );
        LedgerEntry ledger = new LedgerEntry(execId + ":a1", execId.toString(), "a1", 2, 1, "w1", now);

        List<InvariantResult> results = InvariantChecker.verifyAll(
                def,
                List.of(new ExecutionSnapshot(execId.toString(), "COMPLETED", history, List.of(ledger))),
                2_000L,
                4_000L,
                30_000L
        );

        assertThat(results).allMatch(InvariantResult::passed);
    }

    @Test
    void detectsSequenceGapDoubleCompletionMissingTerminalAndDuplicateEffect() {
        WorkflowDefinition def = WorkflowDefinition.builder("seq")
                .activity("a1", "t1")
                .build();
        UUID execId = UUID.randomUUID();
        ObjectNode input = mapper.createObjectNode();
        ObjectNode res = mapper.createObjectNode();
        Instant now = Instant.now();

        List<StoredEvent> badHistory = List.of(
                new StoredEvent(execId, 1L, now, WorkflowStarted.TYPE, new WorkflowStarted(input)),
                // Sequence gap (2 -> 3) and double completion of a1, plus missing terminal event and unfired timer
                new StoredEvent(execId, 3L, now, ActivityCompleted.TYPE, new ActivityCompleted("a1", 1, res)),
                new StoredEvent(execId, 4L, now, ActivityCompleted.TYPE, new ActivityCompleted("a1", 1, res)),
                new StoredEvent(execId, 5L, now, TimerScheduled.TYPE,
                        new TimerScheduled("t1", UUID.randomUUID(), now.plusSeconds(1)))
        );
        LedgerEntry doubleApplied = new LedgerEntry(execId + ":a1", execId.toString(), "a1", 2, 2, "w1", now);

        ExecutionSnapshot snap = new ExecutionSnapshot(
                execId.toString(), "COMPLETED", badHistory, List.of(doubleApplied));

        assertThat(InvariantChecker.checkNoLostSteps(def, List.of(snap)).passed()).isFalse();
        assertThat(InvariantChecker.checkEffectivelyOnce(List.of(snap)).passed()).isFalse();
        assertThat(InvariantChecker.checkHistoryIntegrity(def, List.of(snap)).passed()).isFalse();
        assertThat(InvariantChecker.checkTimers(List.of(snap)).passed()).isFalse();
        assertThat(InvariantChecker.checkLiveness(
                List.of(new ExecutionSnapshot(execId.toString(), "RUNNING", badHistory, List.of()))).passed()).isFalse();
        assertThat(InvariantChecker.checkRecoveryBounds(15_000L, 1_000L, 30_000L).passed()).isFalse();
    }
}
