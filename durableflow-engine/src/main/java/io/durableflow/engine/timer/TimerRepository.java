package io.durableflow.engine.timer;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * PostgreSQL-backed repository for {@code durable_timers}.
 */
@Repository
public class TimerRepository {

    private final JdbcClient jdbcClient;

    public TimerRepository(JdbcClient jdbcClient) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient);
    }

    @Transactional
    public UUID schedule(UUID executionId, String activityId, Instant fireAt) {
        return schedule("default", executionId, activityId, fireAt);
    }

    @Transactional
    public UUID schedule(String namespace, UUID executionId, String activityId, Instant fireAt) {
        UUID timerId = UUID.randomUUID();
        String ns = (namespace == null || namespace.isBlank()) ? "default" : namespace.trim();
        jdbcClient.sql("""
                        INSERT INTO durable_timers (timer_id, namespace, execution_id, activity_id, fire_at, status)
                        VALUES (:timerId, :namespace, :executionId, :activityId, :fireAt, 'PENDING')
                        """)
                .param("timerId", timerId)
                .param("namespace", ns)
                .param("executionId", executionId)
                .param("activityId", activityId)
                .param("fireAt", Timestamp.from(fireAt))
                .update();
        return timerId;
    }

    /**
     * Atomically claims due {@code PENDING} timers using {@code FOR UPDATE SKIP LOCKED}
     * and marks them {@code FIRED}.
     */
    @Transactional
    public List<DurableTimer> claimDueTimers(int limit) {
        Timestamp now = Timestamp.from(Instant.now());
        List<DurableTimer> due = jdbcClient.sql("""
                        SELECT timer_id, execution_id, activity_id, fire_at, status
                        FROM durable_timers
                        WHERE status = 'PENDING' AND fire_at <= :now
                        ORDER BY fire_at ASC
                        FOR UPDATE SKIP LOCKED
                        LIMIT :limit
                        """)
                .param("now", now)
                .param("limit", limit)
                .query((rs, rowNum) -> new DurableTimer(
                        rs.getObject("timer_id", UUID.class),
                        rs.getObject("execution_id", UUID.class),
                        rs.getString("activity_id"),
                        rs.getTimestamp("fire_at").toInstant(),
                        rs.getString("status")
                ))
                .list();

        for (DurableTimer timer : due) {
            jdbcClient.sql("UPDATE durable_timers SET status = 'FIRED' WHERE timer_id = :timerId")
                    .param("timerId", timer.timerId())
                    .update();
        }
        return due;
    }

    @Transactional
    public List<DurableTimer> cancelByActivity(UUID executionId, String activityId) {
        List<DurableTimer> pending = jdbcClient.sql("""
                        SELECT timer_id, execution_id, activity_id, fire_at, status
                        FROM durable_timers
                        WHERE execution_id = :executionId AND activity_id = :activityId AND status = 'PENDING'
                        """)
                .param("executionId", executionId)
                .param("activityId", activityId)
                .query((rs, rowNum) -> new DurableTimer(
                        rs.getObject("timer_id", UUID.class),
                        rs.getObject("execution_id", UUID.class),
                        rs.getString("activity_id"),
                        rs.getTimestamp("fire_at").toInstant(),
                        rs.getString("status")
                ))
                .list();

        jdbcClient.sql("""
                        UPDATE durable_timers
                        SET status = 'CANCELLED'
                        WHERE execution_id = :executionId AND activity_id = :activityId AND status = 'PENDING'
                        """)
                .param("executionId", executionId)
                .param("activityId", activityId)
                .update();
        return pending;
    }

    @Transactional
    public List<DurableTimer> cancelByExecutionId(UUID executionId) {
        List<DurableTimer> pending = jdbcClient.sql("""
                        SELECT timer_id, execution_id, activity_id, fire_at, status
                        FROM durable_timers
                        WHERE execution_id = :executionId AND status = 'PENDING'
                        """)
                .param("executionId", executionId)
                .query((rs, rowNum) -> new DurableTimer(
                        rs.getObject("timer_id", UUID.class),
                        rs.getObject("execution_id", UUID.class),
                        rs.getString("activity_id"),
                        rs.getTimestamp("fire_at").toInstant(),
                        rs.getString("status")
                ))
                .list();

        jdbcClient.sql("""
                        UPDATE durable_timers
                        SET status = 'CANCELLED'
                        WHERE execution_id = :executionId AND status = 'PENDING'
                        """)
                .param("executionId", executionId)
                .update();
        return pending;
    }
}
