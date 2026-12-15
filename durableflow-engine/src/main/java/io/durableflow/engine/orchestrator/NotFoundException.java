package io.durableflow.engine.orchestrator;

/**
 * Thrown when a requested workflow definition, execution, or task does not exist.
 */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}
