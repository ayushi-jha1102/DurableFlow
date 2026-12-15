package io.durableflow.model.definition;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Immutable definition of a workflow DAG.
 *
 * @param name       unique workflow definition name
 * @param version    monotonically increasing version number (1-based when registered)
 * @param activities ordered list of activity definitions forming the workflow DAG
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record WorkflowDefinition(
        String name,
        int version,
        List<ActivityDefinition> activities
) {
    public WorkflowDefinition {
        activities = activities == null ? List.of() : List.copyOf(activities);
    }

    /**
     * Finds an activity definition by its id.
     *
     * @param activityId activity id to look up
     * @return matching activity definition if present
     */
    public Optional<ActivityDefinition> findActivity(String activityId) {
        return activities.stream()
                .filter(a -> a.id().equals(activityId))
                .findFirst();
    }

    /**
     * Creates a new fluent builder for a workflow with the given name.
     *
     * @param name workflow name
     * @return a new builder
     */
    public static Builder builder(String name) {
        return new Builder(name);
    }

    /** Fluent builder for {@link WorkflowDefinition}. */
    public static final class Builder {
        private final String name;
        private int version = 1;
        private final List<ActivityDefinition> activities = new ArrayList<>();

        private Builder(String name) {
            this.name = name;
        }

        public Builder version(int version) {
            this.version = version;
            return this;
        }

        public Builder activity(ActivityDefinition activity) {
            this.activities.add(activity);
            return this;
        }

        public Builder activity(String id, String type) {
            this.activities.add(ActivityDefinition.builder(id, type).build());
            return this;
        }

        public Builder activity(String id, String type, Consumer<ActivityDefinition.Builder> customizer) {
            ActivityDefinition.Builder builder = ActivityDefinition.builder(id, type);
            customizer.accept(builder);
            this.activities.add(builder.build());
            return this;
        }

        public WorkflowDefinition build() {
            return new WorkflowDefinition(name, version, activities);
        }
    }
}
