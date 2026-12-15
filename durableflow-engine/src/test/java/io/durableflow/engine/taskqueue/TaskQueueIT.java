package io.durableflow.engine.taskqueue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.engine.PostgresTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class TaskQueueIT extends PostgresTestBase {

    @Autowired
    private TaskQueue taskQueue;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private ObjectMapper objectMapper;

    private UUID createExecutionRow() {
        String defName = "tq-def-" + UUID.randomUUID();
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
    void concurrentPollersClaimEveryTaskExactlyOnce() throws Exception {
        UUID execId = createExecutionRow();
        int totalTasks = 24;
        String uniqueType = "concurrent-type-" + UUID.randomUUID();
        Set<UUID> enqueuedIds = ConcurrentHashMap.newKeySet();

        for (int i = 0; i < totalTasks; i++) {
            UUID id = taskQueue.enqueue(execId, "act-" + i, uniqueType, 1,
                    objectMapper.createObjectNode().put("index", i));
            enqueuedIds.add(id);
        }

        int threads = 8;
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threads);
        Queue<UUID> claimedIds = new ConcurrentLinkedQueue<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int t = 0; t < threads; t++) {
                String workerId = "worker-" + t;
                pool.submit(() -> {
                    try {
                        startLatch.await(5, TimeUnit.SECONDS);
                        while (true) {
                            Optional<QueuedTask> polled = taskQueue.poll(List.of(uniqueType), workerId);
                            if (polled.isEmpty()) {
                                break;
                            }
                            claimedIds.add(polled.get().id());
                        }
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    } finally {
                        doneLatch.countDown();
                    }
                });
            }

            startLatch.countDown();
            assertThat(doneLatch.await(15, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(claimedIds).hasSize(totalTasks);
        assertThat(claimedIds).containsExactlyInAnyOrderElementsOf(enqueuedIds);
    }
}
