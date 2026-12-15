package io.durableflow.engine.decider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.ActivityCompleted;
import io.durableflow.model.event.ActivityScheduled;
import io.durableflow.model.event.EventSerializer;
import io.durableflow.model.event.StoredEvent;
import io.durableflow.model.event.WorkflowCompleted;
import io.durableflow.model.event.WorkflowStarted;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ReplayVerifierTest {

    private final ObjectMapper mapper = EventSerializer.createDefaultObjectMapper();

    @Test
    void verifiesConsistentCompletedHistory() {
        WorkflowDefinition def = WorkflowDefinition.builder("wf")
                .activity("a1", "t1")
                .build();

        UUID execId = UUID.randomUUID();
        ObjectNode input = mapper.createObjectNode().put("x", 1);
        ObjectNode res = mapper.createObjectNode().put("ok", true);
        ObjectNode wfRes = mapper.createObjectNode().set("a1", res);
        Instant now = Instant.now();

        List<StoredEvent> events = List.of(
                new StoredEvent(execId, 1L, now, WorkflowStarted.TYPE, new WorkflowStarted(input)),
                new StoredEvent(execId, 2L, now, ActivityScheduled.TYPE, new ActivityScheduled("a1", "t1", 1, input)),
                new StoredEvent(execId, 3L, now, ActivityCompleted.TYPE, new ActivityCompleted("a1", 1, res)),
                new StoredEvent(execId, 4L, now, WorkflowCompleted.TYPE, new WorkflowCompleted(wfRes))
        );

        ReplayResult result = ReplayVerifier.verify(execId, def, ExecutionStatus.COMPLETED, events);
        assertThat(result.deterministic()).isTrue();
        assertThat(result.findings()).isEmpty();
        assertThat(result.replayedStatus()).isEqualTo(ExecutionStatus.COMPLETED);
        assertThat(result.eventCount()).isEqualTo(4);
    }

    @Test
    void detectsSequenceGapUnknownActivityAndStatusDivergence() {
        WorkflowDefinition def = WorkflowDefinition.builder("wf")
                .activity("a1", "t1")
                .build();

        UUID execId = UUID.randomUUID();
        ObjectNode input = mapper.createObjectNode();
        Instant now = Instant.now();

        List<StoredEvent> events = List.of(
                new StoredEvent(execId, 1L, now, WorkflowStarted.TYPE, new WorkflowStarted(input)),
                // gap: seq 2 missing; unknown activity "ghost"
                new StoredEvent(execId, 3L, now, ActivityScheduled.TYPE, new ActivityScheduled("ghost", "t1", 1, input))
        );

        ReplayResult result = ReplayVerifier.verify(execId, def, ExecutionStatus.COMPLETED, events);
        assertThat(result.deterministic()).isFalse();
        assertThat(result.findings()).anyMatch(f -> f.contains("Sequence gap"));
        assertThat(result.findings()).anyMatch(f -> f.contains("unknown activity 'ghost'"));
        assertThat(result.findings()).anyMatch(f -> f.contains("Status divergence"));
    }
}
