package io.durableflow.chaos.ledger;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Separate PostgreSQL-backed effect ledger used to prove that at-least-once activity
 * execution produces effectively-once side effects.
 */
public final class EffectLedger {

    private final String jdbcUrl;
    private final String username;
    private final String password;

    public EffectLedger(String jdbcUrl, String username, String password) {
        this.jdbcUrl = Objects.requireNonNull(jdbcUrl, "jdbcUrl must not be null");
        this.username = Objects.requireNonNull(username, "username must not be null");
        this.password = Objects.requireNonNull(password, "password must not be null");
    }

    /**
     * Creates the {@code effect_ledger} and {@code effect_applications} tables if they do not exist.
     */
    public void ensureSchema() {
        try (Connection conn = connect(); Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS effect_ledger (
                        idempotency_key VARCHAR(512) PRIMARY KEY,
                        execution_id    VARCHAR(128) NOT NULL,
                        activity_id     VARCHAR(255) NOT NULL,
                        body_starts     INT          NOT NULL DEFAULT 0,
                        applied_effects INT          NOT NULL DEFAULT 0,
                        last_worker_id  VARCHAR(255),
                        updated_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW()
                    )
                    """);
            stmt.execute("""
                    CREATE INDEX IF NOT EXISTS idx_effect_ledger_execution
                        ON effect_ledger (execution_id)
                    """);
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS effect_applications (
                        idempotency_key VARCHAR(512) PRIMARY KEY,
                        applied_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
                    )
                    """);
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to initialize effect_ledger schema", e);
        }
    }

    /**
     * Increments {@code body_starts} for {@code idempotencyKey} before executing the activity body.
     */
    public void recordStart(String idempotencyKey, String executionId, String activityId, String workerId) {
        String sql = """
                INSERT INTO effect_ledger (idempotency_key, execution_id, activity_id, body_starts, applied_effects, last_worker_id)
                VALUES (?, ?, ?, 1, 0, ?)
                ON CONFLICT (idempotency_key) DO UPDATE
                    SET body_starts    = effect_ledger.body_starts + 1,
                        last_worker_id = EXCLUDED.last_worker_id,
                        updated_at     = NOW()
                """;
        try (Connection conn = connect(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, idempotencyKey);
            ps.setString(2, executionId);
            ps.setString(3, activityId);
            ps.setString(4, workerId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to record activity start in EffectLedger", e);
        }
    }

    /**
     * Atomically applies the side effect at most once per {@code idempotencyKey}.
     *
     * @return {@code true} if this call was the first to apply the effect; {@code false} if already applied
     */
    public boolean recordEffectIfAbsent(String idempotencyKey, String executionId, String activityId) {
        try (Connection conn = connect()) {
            conn.setAutoCommit(false);
            try {
                int inserted;
                try (PreparedStatement insertApp = conn.prepareStatement(
                        "INSERT INTO effect_applications (idempotency_key) VALUES (?) ON CONFLICT (idempotency_key) DO NOTHING")) {
                    insertApp.setString(1, idempotencyKey);
                    inserted = insertApp.executeUpdate();
                }

                if (inserted > 0) {
                    try (PreparedStatement updateLedger = conn.prepareStatement("""
                            INSERT INTO effect_ledger (idempotency_key, execution_id, activity_id, body_starts, applied_effects)
                            VALUES (?, ?, ?, 0, 1)
                            ON CONFLICT (idempotency_key) DO UPDATE
                                SET applied_effects = effect_ledger.applied_effects + 1,
                                    updated_at      = NOW()
                            """)) {
                        updateLedger.setString(1, idempotencyKey);
                        updateLedger.setString(2, executionId);
                        updateLedger.setString(3, activityId);
                        updateLedger.executeUpdate();
                    }
                }
                conn.commit();
                return inserted > 0;
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to record effect in EffectLedger", e);
        }
    }

    /**
     * Returns all ledger entries recorded for {@code executionId}.
     */
    public List<LedgerEntry> findByExecutionId(String executionId) {
        String sql = """
                SELECT idempotency_key, execution_id, activity_id, body_starts,
                       applied_effects, last_worker_id, updated_at
                FROM effect_ledger
                WHERE execution_id = ?
                ORDER BY activity_id ASC
                """;
        List<LedgerEntry> entries = new ArrayList<>();
        try (Connection conn = connect(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, executionId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Timestamp ts = rs.getTimestamp("updated_at");
                    entries.add(new LedgerEntry(
                            rs.getString("idempotency_key"),
                            rs.getString("execution_id"),
                            rs.getString("activity_id"),
                            rs.getInt("body_starts"),
                            rs.getInt("applied_effects"),
                            rs.getString("last_worker_id"),
                            ts != null ? ts.toInstant() : null
                    ));
                }
            }
            return entries;
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to query EffectLedger for execution " + executionId, e);
        }
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, username, password);
    }
}
