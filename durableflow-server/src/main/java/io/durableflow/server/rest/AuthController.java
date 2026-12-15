package io.durableflow.server.rest;

import io.durableflow.server.security.JwtService;
import io.durableflow.server.security.LoginRateLimiter;
import io.durableflow.server.security.Role;
import io.durableflow.server.security.SecurityRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * REST endpoint for authenticating users and issuing short-lived JWT access tokens.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final SecurityRepository securityRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final LoginRateLimiter rateLimiter;

    public AuthController(
            SecurityRepository securityRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            LoginRateLimiter rateLimiter
    ) {
        this.securityRepository = securityRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.rateLimiter = rateLimiter;
    }

    public record LoginRequest(String username, String password) {
    }

    public record LoginResponse(String accessToken, String tokenType, long expiresIn,
                                String username, Role role, String namespace) {
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        if (request == null || request.username() == null || request.username().isBlank()
                || request.password() == null || request.password().isBlank()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiError.of(400, "Bad Request", "Username and password are required", List.of()));
        }

        String clientIp = httpRequest.getRemoteAddr();
        rateLimiter.checkAllowed(clientIp, request.username());

        var userOpt = securityRepository.findUserForAuth(request.username().trim());
        if (userOpt.isEmpty() || !passwordEncoder.matches(request.password(), userOpt.get().passwordHash())) {
            rateLimiter.recordFailure(clientIp, request.username());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiError.of(401, "Unauthorized", "Invalid credentials", List.of()));
        }

        rateLimiter.reset(clientIp, request.username());
        var user = userOpt.get();
        String token = jwtService.issueToken(user.username(), user.role(), user.namespace());
        return ResponseEntity.ok(new LoginResponse(
                token, "Bearer", jwtService.getTtlSeconds(), user.username(), user.role(), user.namespace()));
    }
}
