package io.durableflow.server.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Authenticated caller identity extracted from a validated JWT.
 */
public record CallerIdentity(String username, Role role, String namespace) {

    public static CallerIdentity from(Authentication authentication) {
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            Jwt jwt = jwtAuth.getToken();
            String sub = jwt.getSubject();
            String roleStr = jwt.getClaimAsString("role");
            String ns = jwt.getClaimAsString("namespace");
            Role role = roleStr != null ? Role.valueOf(roleStr) : Role.VIEWER;
            String namespace = (ns == null || ns.isBlank()) ? "default" : ns;
            return new CallerIdentity(sub, role, namespace);
        }
        throw new IllegalStateException("Expected JwtAuthenticationToken");
    }
}
