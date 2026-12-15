package io.durableflow.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.proto.worker.v1.PollRequest;
import io.durableflow.proto.worker.v1.WorkerServiceGrpc;
import io.durableflow.server.grpc.GrpcServerLifecycle;
import io.durableflow.server.rest.StartExecutionRequest;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(
        classes = DurableFlowServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
class SecurityAndIsolationIT {

    private static final String JWT_SECRET = "test-jwt-secret-that-is-at-least-32-bytes-long";

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("durableflow")
            .withUsername("durableflow")
            .withPassword("durableflow");

    static {
        POSTGRES.start();
        Runtime.getRuntime().addShutdownHook(new Thread(POSTGRES::stop));
    }

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("durableflow.grpc.port", () -> "0");
        registry.add("durableflow.grpc.poll-timeout-ms", () -> "300");
        registry.add("durableflow.security.jwt-secret", () -> JWT_SECRET);
        registry.add("durableflow.security.admin-user", () -> "admin");
        registry.add("durableflow.security.admin-password", () -> "admin-pass-123");
        registry.add("management.server.port", () -> "0");
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private GrpcServerLifecycle grpcServerLifecycle;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void configureHttpClient() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Test
    void enforcesRoleMatrixAndRejectsMissingOrExpiredTokens() {
        // Missing token -> 401
        ResponseEntity<String> unauth = restTemplate.getForEntity("/api/v1/executions", String.class);
        assertThat(unauth.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Expired token -> 401
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableSecret<>(
                new SecretKeySpec(JWT_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256")));
        String expired = encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder()
                        .subject("admin")
                        .issuedAt(Instant.now().minusSeconds(120))
                        .expiresAt(Instant.now().minusSeconds(60))
                        .claim("role", "ADMIN")
                        .claim("namespace", "default")
                        .build())).getTokenValue();
        ResponseEntity<String> expiredResp = restTemplate.exchange(
                "/api/v1/executions", HttpMethod.GET, new HttpEntity<>(authHeaders(expired)), String.class);
        assertThat(expiredResp.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String adminToken = login("admin", "admin-pass-123");
        HttpHeaders adminHeaders = authHeaders(adminToken);

        // Create VIEWER and OPERATOR in default namespace
        createUser(adminHeaders, "viewer-u", "pass123", "VIEWER", "default");
        createUser(adminHeaders, "operator-u", "pass123", "OPERATOR", "default");

        HttpHeaders viewerHeaders = authHeaders(login("viewer-u", "pass123"));
        HttpHeaders operatorHeaders = authHeaders(login("operator-u", "pass123"));

        WorkflowDefinition def = WorkflowDefinition.builder("sec-wf-" + UUID.randomUUID())
                .activity("a", "reserve-stock")
                .build();

        // VIEWER cannot POST definitions or executions or admin endpoints -> 403
        assertThat(restTemplate.exchange(
                "/api/v1/definitions", HttpMethod.POST, new HttpEntity<>(def, viewerHeaders), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(restTemplate.exchange(
                "/api/v1/executions", HttpMethod.POST,
                new HttpEntity<>(new StartExecutionRequest("x", objectMapper.createObjectNode()), viewerHeaders),
                String.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(restTemplate.exchange(
                "/api/v1/admin/users", HttpMethod.GET, new HttpEntity<>(viewerHeaders), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // OPERATOR cannot register definitions or access admin endpoints -> 403
        assertThat(restTemplate.exchange(
                "/api/v1/definitions", HttpMethod.POST, new HttpEntity<>(def, operatorHeaders), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(restTemplate.exchange(
                "/api/v1/admin/users", HttpMethod.GET, new HttpEntity<>(operatorHeaders), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // ADMIN can register definition, OPERATOR can start execution, VIEWER can read it
        assertThat(restTemplate.exchange(
                "/api/v1/definitions", HttpMethod.POST, new HttpEntity<>(def, adminHeaders), WorkflowDefinition.class)
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<JsonNode> startResp = restTemplate.exchange(
                "/api/v1/executions",
                HttpMethod.POST,
                new HttpEntity<>(new StartExecutionRequest(def.name(), objectMapper.createObjectNode()), operatorHeaders),
                JsonNode.class);
        assertThat(startResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String execId = startResp.getBody().get("executionId").asText();

        assertThat(restTemplate.exchange(
                "/api/v1/executions/" + execId, HttpMethod.GET, new HttpEntity<>(viewerHeaders), JsonNode.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void enforcesNamespaceIsolationAndGrpcWorkerApiKeys() {
        HttpHeaders adminHeaders = authHeaders(login("admin", "admin-pass-123"));
        createUser(adminHeaders, "tenant-a-op", "pass123", "ADMIN", "tenant-a");
        createUser(adminHeaders, "tenant-b-op", "pass123", "ADMIN", "tenant-b");

        HttpHeaders headersA = authHeaders(login("tenant-a-op", "pass123"));
        HttpHeaders headersB = authHeaders(login("tenant-b-op", "pass123"));

        WorkflowDefinition defA = WorkflowDefinition.builder("ns-iso-" + UUID.randomUUID())
                .activity("step", "reserve-stock")
                .build();
        restTemplate.exchange("/api/v1/definitions", HttpMethod.POST, new HttpEntity<>(defA, headersA), String.class);
        ResponseEntity<JsonNode> execResp = restTemplate.exchange(
                "/api/v1/executions",
                HttpMethod.POST,
                new HttpEntity<>(new StartExecutionRequest(defA.name(), objectMapper.createObjectNode()), headersA),
                JsonNode.class);
        String execIdA = execResp.getBody().get("executionId").asText();

        // Tenant B cannot see or signal Tenant A's execution
        assertThat(restTemplate.exchange(
                "/api/v1/executions/" + execIdA, HttpMethod.GET, new HttpEntity<>(headersB), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(restTemplate.exchange(
                "/api/v1/executions/" + execIdA + "/signals/go",
                HttpMethod.POST,
                new HttpEntity<>(objectMapper.createObjectNode(), headersB),
                String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // gRPC worker API key validation
        ResponseEntity<JsonNode> keyResp = restTemplate.exchange(
                "/api/v1/admin/api-keys",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "tenant-a-key", "namespace", "tenant-a"), adminHeaders),
                JsonNode.class);
        String keyA = keyResp.getBody().get("apiKey").asText();

        ManagedChannel channel = ManagedChannelBuilder
                .forAddress("localhost", grpcServerLifecycle.getPort())
                .usePlaintext()
                .build();
        try {
            // Wrong key -> UNAUTHENTICATED
            WorkerServiceGrpc.WorkerServiceBlockingStub badStub = withBearer(channel, "df_live_invalid");
            assertThatThrownBy(() -> badStub.pollTask(PollRequest.newBuilder()
                    .setWorkerId("w1").addActivityTypes("reserve-stock").build()))
                    .isInstanceOf(StatusRuntimeException.class)
                    .extracting(e -> ((StatusRuntimeException) e).getStatus().getCode())
                    .isEqualTo(Status.Code.UNAUTHENTICATED);

            // Key for tenant-a polling tenant-b -> PERMISSION_DENIED
            WorkerServiceGrpc.WorkerServiceBlockingStub stubA = withBearer(channel, keyA);
            assertThatThrownBy(() -> stubA.pollTask(PollRequest.newBuilder()
                    .setNamespace("tenant-b").setWorkerId("w1").addActivityTypes("reserve-stock").build()))
                    .isInstanceOf(StatusRuntimeException.class)
                    .extracting(e -> ((StatusRuntimeException) e).getStatus().getCode())
                    .isEqualTo(Status.Code.PERMISSION_DENIED);
        } finally {
            channel.shutdownNow();
        }
    }

    @Test
    void rateLimitsRepeatedFailedLogins() {
        String user = "ratelimit-user-" + UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            ResponseEntity<String> resp = restTemplate.postForEntity(
                    "/api/v1/auth/login",
                    Map.of("username", user, "password", "wrong"),
                    String.class);
            assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        ResponseEntity<String> locked = restTemplate.postForEntity(
                "/api/v1/auth/login",
                Map.of("username", user, "password", "wrong"),
                String.class);
        assertThat(locked.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    private static WorkerServiceGrpc.WorkerServiceBlockingStub withBearer(ManagedChannel ch, String token) {
        Metadata md = new Metadata();
        md.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
        return WorkerServiceGrpc.newBlockingStub(ch).withInterceptors(MetadataUtils.newAttachHeadersInterceptor(md));
    }

    private String login(String username, String password) {
        ResponseEntity<JsonNode> resp = restTemplate.postForEntity(
                "/api/v1/auth/login", Map.of("username", username, "password", password), JsonNode.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        return resp.getBody().get("accessToken").asText();
    }

    private void createUser(HttpHeaders adminHeaders, String u, String p, String role, String ns) {
        ResponseEntity<JsonNode> resp = restTemplate.exchange(
                "/api/v1/admin/users",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("username", u, "password", p, "role", role, "namespace", ns), adminHeaders),
                JsonNode.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    private static HttpHeaders authHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }
}
