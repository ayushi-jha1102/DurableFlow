package io.durableflow.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Immutable workflow definition describing a DAG of activities.
 *
 * @param name       unique workflow definition name
 * @param version    1-based version assigned on registration
 * @param activities ordered list of activity definitions forming the DAG
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record WorkflowDefinition(
        @JsonProperty("name") String name,
        @JsonProperty("version") int version,
        @JsonProperty("activities") List<ActivityDefinition> activities
) {
    @JsonCreator
    public WorkflowDefinition {
        activities = activities == null ? List.of() : List.copyOf(activities);
    }

    /**
     * Returns a copy of this definition with the specified version.
     */
    public WorkflowDefinition withVersion(int newVersion) {
        return new WorkflowDefinition(name, newVersion, activities);
    }

    /**
     * Looks up an activity by id.
     */
    public Optional<ActivityDefinition> findActivity(String id) {
        return activities.stream().filter(a -> a.id().equals(id)).findFirst();
    }

    public static Builder builder(String name) {
        return new Builder(name);
    }

    /**
     * Fluent builder for {@link WorkflowDefinition}.
     */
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

        public Builder activity(String id, String type, Consumer<ActivityDefinition.Builder> customizer) {
            ActivityDefinition.Builder builder = ActivityDefinition.builder(id, type);
            customizer.accept(builder);
            this.activities.add(builder.build());
            return this;
        }

        public Builder activity(String id, String type) {
            this.activities.add(ActivityDefinition.builder(id, type).build());
            return this;
        }

        public WorkflowDefinition build() {
            return new WorkflowDefinition(name, version, activities);
        }
    }
}
