package io.durableflow.model;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates {@link WorkflowDefinition} instances before registration, collecting all errors.
 */
public final class DefinitionValidator {

    private static final int MAX_RETRY_ATTEMPTS = 100;
    private static final long MAX_INITIAL_INTERVAL_MS = 3_600_000L;
    private static final long MAX_INTERVAL_MS = 86_400_000L;
    private static final double MAX_BACKOFF_COEFFICIENT = 10.0;

    /**
     * Validates the workflow definition against structural, retry, and registered-type rules.
     *
     * @param definition      workflow definition to validate
     * @param registeredTypes set of known activity types that workers can execute
     * @return {@link ValidationResult} containing all validation errors, or {@link ValidationResult#ok()}
     */
    public ValidationResult validate(WorkflowDefinition definition, Set<String> registeredTypes) {
        List<String> errors = new ArrayList<>();
        if (definition == null) {
            errors.add("Workflow definition must not be null");
            return ValidationResult.fail(errors);
        }

        if (definition.name() == null || definition.name().isBlank()) {
            errors.add("Workflow name must not be blank");
        }

        List<ActivityDefinition> activities = definition.activities();
        if (activities == null || activities.isEmpty()) {
            errors.add("Workflow must contain at least one activity");
            return ValidationResult.fail(errors);
        }

        Set<String> knownTypes = registeredTypes == null ? Set.of() : registeredTypes;
        Set<String> ids = new HashSet<>();
        Set<String> duplicates = new HashSet<>();

        for (int i = 0; i < activities.size(); i++) {
            ActivityDefinition activity = activities.get(i);
            if (activity == null) {
                errors.add("Activity at index " + i + " must not be null");
                continue;
            }
            if (activity.id() == null || activity.id().isBlank()) {
                errors.add("Activity at index " + i + " must have a non-blank id");
            } else if (!ids.add(activity.id())) {
                duplicates.add(activity.id());
            }

            if (activity.type() == null || activity.type().isBlank()) {
                errors.add("Activity '" + safeId(activity, i) + "' must have a non-blank type");
            } else if (!knownTypes.contains(activity.type())) {
                errors.add("Activity '" + safeId(activity, i) + "' has unregistered type '" + activity.type() + "'");
            }

            validateRetryPolicy(activity, i, errors);
            validateTimeouts(activity, i, errors);
        }

        for (String duplicate : duplicates) {
            errors.add("Duplicate activity id: '" + duplicate + "'");
        }

        validateDependenciesAndConditions(activities, ids, errors);
        checkAcyclicWithKahn(activities, ids, errors);

        return errors.isEmpty() ? ValidationResult.ok() : ValidationResult.fail(errors);
    }

    private void validateRetryPolicy(ActivityDefinition activity, int index, List<String> errors) {
        RetryPolicy policy = activity.retryPolicy();
        if (policy == null) {
            return;
        }
        String label = safeId(activity, index);
        if (policy.maxAttempts() < 1 || policy.maxAttempts() > MAX_RETRY_ATTEMPTS) {
            errors.add("Activity '" + label + "' retryPolicy.maxAttempts must be between 1 and " + MAX_RETRY_ATTEMPTS);
        }
        if (policy.initialIntervalMs() < 0 || policy.initialIntervalMs() > MAX_INITIAL_INTERVAL_MS) {
            errors.add("Activity '" + label + "' retryPolicy.initialIntervalMs must be between 0 and " + MAX_INITIAL_INTERVAL_MS);
        }
        if (policy.backoffCoefficient() < 1.0 || policy.backoffCoefficient() > MAX_BACKOFF_COEFFICIENT) {
            errors.add("Activity '" + label + "' retryPolicy.backoffCoefficient must be between 1.0 and " + MAX_BACKOFF_COEFFICIENT);
        }
        if (policy.maxIntervalMs() < policy.initialIntervalMs() || policy.maxIntervalMs() > MAX_INTERVAL_MS) {
            errors.add("Activity '" + label + "' retryPolicy.maxIntervalMs must be >= initialIntervalMs and <= " + MAX_INTERVAL_MS);
        }
        if (policy.jitter() < 0.0 || policy.jitter() > 1.0) {
            errors.add("Activity '" + label + "' retryPolicy.jitter must be between 0.0 and 1.0");
        }
    }

    private void validateTimeouts(ActivityDefinition activity, int index, List<String> errors) {
        TimeoutPolicy timeouts = activity.timeouts();
        if (timeouts == null) {
            return;
        }
        String label = safeId(activity, index);
        if (timeouts.startToCloseMs() <= 0) {
            errors.add("Activity '" + label + "' timeouts.startToCloseMs must be > 0");
        }
        if (timeouts.scheduleToCloseMs() < timeouts.startToCloseMs()) {
            errors.add("Activity '" + label + "' timeouts.scheduleToCloseMs must be >= startToCloseMs");
        }
    }

    private void validateDependenciesAndConditions(
            List<ActivityDefinition> activities,
            Set<String> validIds,
            List<String> errors
    ) {
        for (int i = 0; i < activities.size(); i++) {
            ActivityDefinition activity = activities.get(i);
            if (activity == null) {
                continue;
            }
            String label = safeId(activity, i);
            for (String dep : activity.dependsOn()) {
                if (dep == null || !validIds.contains(dep)) {
                    errors.add("Activity '" + label + "' dependsOn unknown activity '" + dep + "'");
                } else if (dep.equals(activity.id())) {
                    errors.add("Activity '" + label + "' cannot depend on itself");
                }
            }

            Condition condition = activity.condition();
            if (condition != null) {
                if (condition.activityId() == null || condition.activityId().isBlank()) {
                    errors.add("Activity '" + label + "' condition.activityId must not be blank");
                } else if (!validIds.contains(condition.activityId())) {
                    errors.add("Activity '" + label + "' condition references unknown activity '" + condition.activityId() + "'");
                } else if (condition.activityId().equals(activity.id())) {
                    errors.add("Activity '" + label + "' condition cannot reference itself");
                }
                if (condition.key() == null || condition.key().isBlank()) {
                    errors.add("Activity '" + label + "' condition.key must not be blank");
                }
                if (condition.operator() == null) {
                    errors.add("Activity '" + label + "' condition.operator must not be null");
                }
                if (condition.expectedValue() == null) {
                    errors.add("Activity '" + label + "' condition.expectedValue must not be null");
                }
            }
        }
    }

    private void checkAcyclicWithKahn(
            List<ActivityDefinition> activities,
            Set<String> validIds,
            List<String> errors
    ) {
        Map<String, Integer> inDegree = new HashMap<>();
        Map<String, List<String>> dependents = new HashMap<>();

        for (String id : validIds) {
            inDegree.put(id, 0);
            dependents.put(id, new ArrayList<>());
        }

        for (ActivityDefinition activity : activities) {
            if (activity == null || activity.id() == null || activity.id().isBlank()) {
                continue;
            }
            String id = activity.id();
            // Deduplicate edges in case dependsOn lists the same id twice
            Set<String> seenDeps = new HashSet<>();
            for (String dep : activity.dependsOn()) {
                if (validIds.contains(dep) && !dep.equals(id) && seenDeps.add(dep)) {
                    inDegree.merge(id, 1, Integer::sum);
                    dependents.get(dep).add(id);
                }
            }
        }

        Deque<String> queue = new ArrayDeque<>();
        for (Map.Entry<String, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                queue.add(entry.getKey());
            }
        }

        int visited = 0;
        while (!queue.isEmpty()) {
            String current = queue.poll();
            visited++;
            for (String next : dependents.getOrDefault(current, List.of())) {
                int remaining = inDegree.merge(next, -1, Integer::sum);
                if (remaining == 0) {
                    queue.add(next);
                }
            }
        }

        if (visited < validIds.size()) {
            errors.add("Workflow contains a dependency cycle");
        }
    }

    private static String safeId(ActivityDefinition activity, int index) {
        return (activity.id() != null && !activity.id().isBlank()) ? activity.id() : ("#" + index);
    }
}
