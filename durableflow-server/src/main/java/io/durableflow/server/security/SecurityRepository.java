package io.durableflow.server.security;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * PostgreSQL-backed repository for namespaces, users, and hashed worker API keys.
 */
@Repository
public class SecurityRepository {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbcClient;

    public SecurityRepository(JdbcClient jdbcClient) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient);
    }

    public record UserWithHash(UUID id, String username, String passwordHash, Role role, String namespace) {
    }

    public record UserAccount(UUID id, String username, Role role, String namespace, Instant createdAt) {
    }

    public record NamespaceRecord(String name, Instant createdAt) {
    }

    public record ApiKeyInfo(UUID id, String name, String keyPrefix, String namespace, Instant revokedAt, Instant createdAt) {
    }

    public record CreatedApiKey(UUID id, String name, String apiKey, String keyPrefix, String namespace, Instant createdAt) {
    }

    @Transactional
    public void seedAdminIfEmpty(String username, String rawPassword, PasswordEncoder encoder) {
        long count = jdbcClient.sql("SELECT COUNT(*) FROM users").query(Long.class).single();
        if (count > 0 || username == null || username.isBlank() || rawPassword == null || rawPassword.isBlank()) {
            return;
        }
        createNamespace("default");
        createUser(username.trim(), rawPassword, Role.ADMIN, "default", encoder);
    }

    @Transactional(readOnly = true)
    public Optional<UserWithHash> findUserForAuth(String username) {
        return jdbcClient.sql("""
                        SELECT id, username, password_hash, role, namespace
                        FROM users
                        WHERE username = :username
                        """)
                .param("username", username)
                .query((rs, rowNum) -> new UserWithHash(
                        rs.getObject("id", UUID.class),
                        rs.getString("username"),
                        rs.getString("password_hash"),
                        Role.valueOf(rs.getString("role")),
                        rs.getString("namespace")
                ))
                .optional();
    }

    @Transactional
    public UserAccount createUser(
            String username,
            String rawPassword,
            Role role,
            String namespace,
            PasswordEncoder encoder
    ) {
        if (username == null || username.isBlank() || rawPassword == null || rawPassword.isBlank()) {
            throw new IllegalArgumentException("Username and password must not be blank");
        }
        String ns = (namespace == null || namespace.isBlank()) ? "default" : namespace.trim();
        createNamespace(ns);
        UUID id = UUID.randomUUID();
        String hash = encoder.encode(rawPassword);
        jdbcClient.sql("""
                        INSERT INTO users (id, username, password_hash, role, namespace)
                        VALUES (:id, :username, :hash, :role, :namespace)
                        """)
                .param("id", id)
                .param("username", username.trim())
                .param("hash", hash)
                .param("role", role.name())
                .param("namespace", ns)
                .update();
        return new UserAccount(id, username.trim(), role, ns, Instant.now());
    }

    @Transactional(readOnly = true)
    public List<UserAccount> listUsers() {
        return jdbcClient.sql("""
                        SELECT id, username, role, namespace, created_at
                        FROM users
                        ORDER BY created_at ASC
                        """)
                .query((rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp("created_at");
                    return new UserAccount(
                            rs.getObject("id", UUID.class),
                            rs.getString("username"),
                            Role.valueOf(rs.getString("role")),
                            rs.getString("namespace"),
                            ts != null ? ts.toInstant() : null
                    );
                })
                .list();
    }

    @Transactional
    public NamespaceRecord createNamespace(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Namespace name must not be blank");
        }
        String trimmed = name.trim();
        jdbcClient.sql("INSERT INTO namespaces (name) VALUES (:name) ON CONFLICT DO NOTHING")
                .param("name", trimmed)
                .update();
        return jdbcClient.sql("SELECT name, created_at FROM namespaces WHERE name = :name")
                .param("name", trimmed)
                .query((rs, rowNum) -> new NamespaceRecord(
                        rs.getString("name"),
                        rs.getTimestamp("created_at").toInstant()))
                .single();
    }

    @Transactional(readOnly = true)
    public List<NamespaceRecord> listNamespaces() {
        return jdbcClient.sql("SELECT name, created_at FROM namespaces ORDER BY name ASC")
                .query((rs, rowNum) -> new NamespaceRecord(
                        rs.getString("name"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    @Transactional
    public CreatedApiKey createApiKey(String name, String namespace) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("API key name must not be blank");
        }
        String ns = (namespace == null || namespace.isBlank()) ? "default" : namespace.trim();
        createNamespace(ns);

        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        String rawKey = "df_live_" + HexFormat.of().formatHex(bytes);
        String prefix = rawKey.substring(0, 14);
        String hash = sha256Hex(rawKey);
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();

        jdbcClient.sql("""
                        INSERT INTO worker_api_keys (id, name, key_hash, key_prefix, namespace)
                        VALUES (:id, :name, :hash, :prefix, :namespace)
                        """)
                .param("id", id)
                .param("name", name.trim())
                .param("hash", hash)
                .param("prefix", prefix)
                .param("namespace", ns)
                .update();

        return new CreatedApiKey(id, name.trim(), rawKey, prefix, ns, now);
    }

    @Transactional(readOnly = true)
    public List<ApiKeyInfo> listApiKeys(String namespace) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, name, key_prefix, namespace, revoked_at, created_at
                FROM worker_api_keys
                """);
        if (namespace != null && !namespace.isBlank()) {
            sql.append(" WHERE namespace = :namespace");
        }
        sql.append(" ORDER BY created_at DESC");
        JdbcClient.StatementSpec spec = jdbcClient.sql(sql.toString());
        if (namespace != null && !namespace.isBlank()) {
            spec = spec.param("namespace", namespace.trim());
        }
        return spec.query((rs, rowNum) -> {
            Timestamp revoked = rs.getTimestamp("revoked_at");
            Timestamp created = rs.getTimestamp("created_at");
            return new ApiKeyInfo(
                    rs.getObject("id", UUID.class),
                    rs.getString("name"),
                    rs.getString("key_prefix"),
                    rs.getString("namespace"),
                    revoked != null ? revoked.toInstant() : null,
                    created != null ? created.toInstant() : null
            );
        }).list();
    }

    @Transactional(readOnly = true)
    public Optional<String> validateApiKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            return Optional.empty();
        }
        String hash = sha256Hex(rawKey.trim());
        return jdbcClient.sql("""
                        SELECT namespace
                        FROM worker_api_keys
                        WHERE key_hash = :hash AND revoked_at IS NULL
                        """)
                .param("hash", hash)
                .query(String.class)
                .optional();
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
