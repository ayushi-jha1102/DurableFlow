package io.durableflow.worker;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a method as a DurableFlow activity handler for the specified activity type.
 * The annotated method must accept a single {@link ActivityContext} parameter.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Activity {

    /**
     * Activity type name routed by the DurableFlow engine.
     *
     * @return activity type
     */
    String value();

    /**
     * Optional human-readable description exposed via {@code GET /api/v1/activity-types}.
     *
     * @return description
     */
    String description() default "";
}
