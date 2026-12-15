package io.durableflow.worker;

/**
 * Functional interface for implementing a DurableFlow activity.
 */
@FunctionalInterface
public interface ActivityHandler {

    /**
     * Executes the activity logic.
     *
     * @param context task execution context
     * @return optional result object (serialized to JSON via Jackson)
     * @throws Exception if execution fails; throw {@link NonRetryableException} for permanent failures
     */
    Object execute(ActivityContext context) throws Exception;
}
