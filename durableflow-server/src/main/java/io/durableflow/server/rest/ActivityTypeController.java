package io.durableflow.server.rest;

import io.durableflow.server.security.CallerIdentity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Namespace-scoped endpoint listing available activity types and worker-supplied descriptions.
 */
@RestController
@RequestMapping("/api/v1/activity-types")
public class ActivityTypeController {

    private final ActivityTypeRepository repository;

    public ActivityTypeController(ActivityTypeRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    public List<ActivityTypeRepository.ActivityTypeInfo> list(Authentication authentication) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        return repository.listForNamespace(caller.namespace());
    }
}
