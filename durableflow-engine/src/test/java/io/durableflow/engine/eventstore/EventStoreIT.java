package io.durableflow.engine.eventstore;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.durableflow.engine.PostgresTestBase;
import io.durableflow.model.event.ActivityScheduled;
import io.durableflow.model.event.ActivityStarted;
import io.durableflow.model.event.HistoryEvent;
import io.durableflow.model.event.StoredEvent;
import io.durableflow.model.event.WorkflowStarted;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventStoreIT extends PostgresTestBase {

    @Autowired
    private EventStore eventStore;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private ObjectMapper objectMapper;

    private UUID createExecutionRow() {
        String defName = "test-def-" + UUID.randomUUID();
        jdbcClient.sql("INSERT INTO workflow_definitions (name, version, json) VALUES (:name, 1, '{}'::jsonb)")
                .param("name", defName)
                .update();

        UUID execId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO executions (id, definition_name, definition_version, status)
                        VALUES (:id, :name, 1, 'RUNNING')
                        """)
                .param("id", execId)
                .param("name", defName)
                .update();
        return execId;
    }

    @Test
    void appendsAtomicallyAndLoadsInSequenceOrder() {
        UUID execId = createExecutionRow();
        ObjectNode input = objectMapper.createObjectNode().put("orderId", "ord-1");

        List<HistoryEvent> batch = List.of(
                new WorkflowStarted(input),
                new ActivityScheduled("a1", "reserve-stock", 1, input),
                new ActivityStarted("a1", 1, "worker-1")
        );

        eventStore.append(execId, 0L, batch);

        List<StoredEvent> loaded = eventStore.load(execId);
        assertThat(loaded).hasSize(3);
        assertThat(loaded).extracting(StoredEvent::sequenceNumber).containsExactly(1L, 2L, 3L);
        assertThat(loaded).extracting(StoredEvent::payload).containsExactlyElementsOf(batch);
    }

    @Test
    void throwsOnStaleExpectedSequence() {
        UUID execId = createExecutionRow();
        eventStore.append(execId, 0L, List.of(new WorkflowStarted(objectMapper.createObjectNode())));

        assertThatThrownBy(() -> eventStore.append(execId, 0L, List.of(new ActivityStarted("a1", 1, "w1"))))
                .isInstanceOf(ConcurrencyConflictException.class);
    }

    @Test
    void concurrentAppendsToSameSequenceAllowOnlyOneWinner() throws Exception {
        UUID execId = createExecutionRow();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> writer = () -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                try {
                    eventStore.append(execId, 0L, List.of(new WorkflowStarted(objectMapper.createObjectNode())));
                    return true;
                } catch (ConcurrencyConflictException ex) {
                    return false;
                }
            };

            Future<Boolean> f1 = pool.submit(writer);
            Future<Boolean> f2 = pool.submit(writer);
            ready.await(5, TimeUnit.SECONDS);
            go.countDown();

            List<Boolean> results = new ArrayList<>();
            results.add(f1.get(10, TimeUnit.SECONDS));
            results.add(f2.get(10, TimeUnit.SECONDS));

            assertThat(results).containsExactlyInAnyOrder(true, false);
            assertThat(eventStore.load(execId)).hasSize(1);
        }
    }
}
