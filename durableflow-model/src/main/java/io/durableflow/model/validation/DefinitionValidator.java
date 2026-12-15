package io.durableflow.model.validation;

import io.durableflow.model.definition.ActivityCondition;
import io.durableflow.model.definition.ActivityDefinition;
import io.durableflow.model.definition.RetryPolicy;
import io.durableflow.model.definition.TimeoutPolicy;
import io.durableflow.model.definition.WorkflowDefinition;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;

/**
 * Validates {@link WorkflowDefinition} instances before registration.
 * Collects all structural, referential, topological, and policy errors rather than failing fast.
 */
public final class DefinitionValidator {

    public static final int MAX_RETRY_ATTEMPTS = 100;
    public static final long MAX_INITIAL_INTERVAL_MS = 3_600_000L;
    public static final double MAX_BACKOFF_COEFFICIENT = 100.0;
    public static final long MAX_INTERVAL_MS = 86_400_000L;
    public static final long MAX_TIMEOUT_MS = 86_400_000L;

    /**
     * Validates a workflow definition against structural rules and the set of registered activity types.
     *
     * @param definition              workflow definition to validate
     * @param registeredActivityTypes set of activity type names known to the system
     * @return validation result containing all discovered errors
     */
    public ValidationResult validate(WorkflowDefinition definition, Set<String> registeredActivityTypes) {
        Objects.requireNonNull(registeredActivityTypes, "registeredActivityTypes must not be null");
        List<String> errors = new ArrayList<>();

        if (definition == null) {
            errors.add("Workflow definition must not be null");
            return ValidationResult.of(errors);
        }

        if (definition.name() == null || definition.name().isBlank()) {
            errors.add("Workflow name must not be blank");
        }
        if (definition.version() < 0) {
            errors.add("Workflow version must not be negative: " + definition.version());
        }

        List<ActivityDefinition> activities = definition.activities();
        if (activities.isEmpty()) {
            errors.add("Workflow must contain at least one activity");
            return ValidationResult.of(errors);
        }

        Map<String, ActivityDefinition> byId = new LinkedHashMap<>();
        Set<String> duplicateIds = new HashSet<>();

        for (int i = 0; i < activities.size(); i++) {
            ActivityDefinition activity = activities.get(i);
            if (activity == null) {
                errors.add("Activity at index " + i + " must not be null");
                continue;
            }
            if (activity.id() == null || activity.id().isBlank()) {
                errors.add("Activity at index " + i + " must have a non-blank id");
            } else if (byId.containsKey(activity.id())) {
                if (duplicateIds.add(activity.id())) {
                    errors.add("Duplicate activity id: '" + activity.id() + "'");
                }
            } else {
                byId.put(activity.id(), activity);
            }

            if (activity.isWorkerActivity()) {
                if (activity.type() == null || activity.type().isBlank()) {
                    errors.add("Activity '" + safeId(activity) + "' must have a non-blank type");
                } else if (!registeredActivityTypes.contains(activity.type())) {
                    errors.add("Activity '" + safeId(activity) + "' references unregistered type '" + activity.type() + "'");
                }
            } else if (activity.isTimerActivity()) {
                if (activity.delaySeconds() == null || activity.delaySeconds() < 0) {
                    errors.add("Timer activity '" + safeId(activity) + "' must specify delaySeconds >= 0");
                }
            } else if (activity.isChildWorkflowActivity()) {
                if (activity.childWorkflow().name() == null || activity.childWorkflow().name().isBlank()) {
                    errors.add("Child workflow activity '" + safeId(activity) + "' must specify a non-blank name");
                }
                if (activity.childWorkflow().version() != null && activity.childWorkflow().version() < 1) {
                    errors.add("Child workflow activity '" + safeId(activity) + "' version must be >= 1");
                }
            }

            if (activity.delaySeconds() != null && activity.delaySeconds() < 0) {
                errors.add("Activity '" + safeId(activity) + "' delaySeconds must not be negative");
            }

            validateRetryPolicy(activity, errors);
            validateTimeouts(activity, errors);
        }

        validateDependenciesAndConditions(activities, byId.keySet(), errors);
        detectCycles(byId, errors);

        return ValidationResult.of(errors);
    }

    private void validateDependenciesAndConditions(
            List<ActivityDefinition> activities,
            Set<String> knownIds,
            List<String> errors
    ) {
        for (ActivityDefinition activity : activities) {
            if (activity == null) {
                continue;
            }
            String id = safeId(activity);
            for (String dep : activity.dependsOn()) {
                if (dep == null || dep.isBlank()) {
                    errors.add("Activity '" + id + "' has a blank dependency id");
                } else if (dep.equals(activity.id())) {
                    errors.add("Activity '" + id + "' cannot depend on itself");
                } else if (!knownIds.contains(dep)) {
                    errors.add("Activity '" + id + "' depends on unknown activity '" + dep + "'");
                }
            }

            ActivityCondition condition = activity.condition();
            if (condition != null) {
                if (condition.activityId() == null || condition.activityId().isBlank()) {
                    errors.add("Activity '" + id + "' condition must specify a non-blank activityId");
                } else if (condition.activityId().equals(activity.id())) {
                    errors.add("Activity '" + id + "' condition cannot reference itself");
                } else if (!knownIds.contains(condition.activityId())) {
                    errors.add("Activity '" + id + "' condition references unknown activity '" + condition.activityId() + "'");
                }
                if (condition.key() == null || condition.key().isBlank()) {
                    errors.add("Activity '" + id + "' condition must specify a non-blank key");
                }
                if (condition.operator() == null) {
                    errors.add("Activity '" + id + "' condition must specify an operator");
                }
            }
        }
    }

    private void detectCycles(Map<String, ActivityDefinition> byId, List<String> errors) {
        if (byId.isEmpty()) {
            return;
        }
        Map<String, Integer> inDegree = new HashMap<>();
        Map<String, List<String>> dependents = new HashMap<>();

        for (String id : byId.keySet()) {
            inDegree.put(id, 0);
            dependents.put(id, new ArrayList<>());
        }

        for (ActivityDefinition activity : byId.values()) {
            for (String dep : activity.dependsOn()) {
                if (dep != null && byId.containsKey(dep) && !dep.equals(activity.id())) {
                    dependents.get(dep).add(activity.id());
                    inDegree.merge(activity.id(), 1, Integer::sum);
                }
            }
        }

        Queue<String> queue = new ArrayDeque<>();
        for (Map.Entry<String, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                queue.add(entry.getKey());
            }
        }

        int visited = 0;
        while (!queue.isEmpty()) {
            String current = queue.poll();
            visited++;
            for (String next : dependents.get(current)) {
                int remaining = inDegree.get(next) - 1;
                inDegree.put(next, remaining);
                if (remaining == 0) {
                    queue.add(next);
                }
            }
        }

        if (visited < byId.size()) {
            List<String> cycleNodes = inDegree.entrySet().stream()
                    .filter(e -> e.getValue() > 0)
                    .map(Map.Entry::getKey)
                    .sorted()
                    .toList();
            errors.add("Workflow graph contains a cycle involving activities: " + cycleNodes);
        }
    }

    private void validateRetryPolicy(ActivityDefinition activity, List<String> errors) {
        RetryPolicy policy = activity.retryPolicy();
        String id = safeId(activity);
        if (policy.maxAttempts() < 1 || policy.maxAttempts() > MAX_RETRY_ATTEMPTS) {
            errors.add("Activity '" + id + "' retryPolicy.maxAttempts must be between 1 and " + MAX_RETRY_ATTEMPTS);
        }
        if (policy.initialIntervalMs() < 0 || policy.initialIntervalMs() > MAX_INITIAL_INTERVAL_MS) {
            errors.add("Activity '" + id + "' retryPolicy.initialIntervalMs must be between 0 and " + MAX_INITIAL_INTERVAL_MS);
        }
        if (policy.backoffCoefficient() < 1.0 || policy.backoffCoefficient() > MAX_BACKOFF_COEFFICIENT) {
            errors.add("Activity '" + id + "' retryPolicy.backoffCoefficient must be between 1.0 and " + MAX_BACKOFF_COEFFICIENT);
        }
        if (policy.maxIntervalMs() < policy.initialIntervalMs() || policy.maxIntervalMs() > MAX_INTERVAL_MS) {
            errors.add("Activity '" + id + "' retryPolicy.maxIntervalMs must be >= initialIntervalMs and <= " + MAX_INTERVAL_MS);
        }
        if (policy.jitter() < 0.0 || policy.jitter() > 1.0) {
            errors.add("Activity '" + id + "' retryPolicy.jitter must be between 0.0 and 1.0");
        }
    }

    private void validateTimeouts(ActivityDefinition activity, List<String> errors) {
        TimeoutPolicy timeouts = activity.timeouts();
        String id = safeId(activity);
        if (timeouts.startToCloseMs() <= 0 || timeouts.startToCloseMs() > MAX_TIMEOUT_MS) {
            errors.add("Activity '" + id + "' timeouts.startToCloseMs must be between 1 and " + MAX_TIMEOUT_MS);
        }
        if (timeouts.scheduleToCloseMs() < timeouts.startToCloseMs() || timeouts.scheduleToCloseMs() > MAX_TIMEOUT_MS) {
            errors.add("Activity '" + id + "' timeouts.scheduleToCloseMs must be >= startToCloseMs and <= " + MAX_TIMEOUT_MS);
        }
    }

    private static String safeId(ActivityDefinition activity) {
        return activity.id() == null || activity.id().isBlank() ? "<unnamed>" : activity.id();
    }
}
