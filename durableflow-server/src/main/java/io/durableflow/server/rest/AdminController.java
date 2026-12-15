package io.durableflow.server.rest;

import io.durableflow.server.security.Role;
import io.durableflow.server.security.SecurityRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Admin-only REST endpoints for managing namespaces, users, and worker API keys.
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {

    private final SecurityRepository securityRepository;
    private final PasswordEncoder passwordEncoder;

    public AdminController(SecurityRepository securityRepository, PasswordEncoder passwordEncoder) {
        this.securityRepository = securityRepository;
        this.passwordEncoder = passwordEncoder;
    }

    public record CreateNamespaceRequest(String name) {
    }

    public record CreateUserRequest(String username, String password, Role role, String namespace) {
    }

    public record CreateApiKeyRequest(String name, String namespace) {
    }

    @PostMapping("/namespaces")
    public ResponseEntity<SecurityRepository.NamespaceRecord> createNamespace(
            @RequestBody CreateNamespaceRequest request
    ) {
        String name = request != null ? request.name() : null;
        return ResponseEntity.status(HttpStatus.CREATED).body(securityRepository.createNamespace(name));
    }

    @GetMapping("/namespaces")
    public List<SecurityRepository.NamespaceRecord> listNamespaces() {
        return securityRepository.listNamespaces();
    }

    @PostMapping("/users")
    public ResponseEntity<SecurityRepository.UserAccount> createUser(@RequestBody CreateUserRequest request) {
        if (request == null || request.role() == null) {
            throw new IllegalArgumentException("username, password, and role are required");
        }
        SecurityRepository.UserAccount created = securityRepository.createUser(
                request.username(), request.password(), request.role(), request.namespace(), passwordEncoder);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/users")
    public List<SecurityRepository.UserAccount> listUsers() {
        return securityRepository.listUsers();
    }

    @PostMapping("/api-keys")
    public ResponseEntity<SecurityRepository.CreatedApiKey> createApiKey(@RequestBody CreateApiKeyRequest request) {
        String name = request != null ? request.name() : null;
        String namespace = request != null ? request.namespace() : "default";
        return ResponseEntity.status(HttpStatus.CREATED).body(securityRepository.createApiKey(name, namespace));
    }

    @GetMapping("/api-keys")
    public List<SecurityRepository.ApiKeyInfo> listApiKeys(@RequestParam(required = false) String namespace) {
        return securityRepository.listApiKeys(namespace);
    }
}
