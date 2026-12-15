package io.durableflow.worker;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry mapping activity type names to {@link ActivityHandler} implementations.
 * Supports both functional registration and {@link Activity}-annotated handler objects.
 */
public final class ActivityRegistry {

    private final Map<String, ActivityHandler> handlers = new ConcurrentHashMap<>();
    private final Map<String, String> descriptions = new ConcurrentHashMap<>();

    /**
     * Registers a functional handler for the given activity type.
     *
     * @param activityType activity type name
     * @param handler      handler function
     * @return this registry for fluent chaining
     */
    public ActivityRegistry register(String activityType, ActivityHandler handler) {
        return register(activityType, "", handler);
    }

    /**
     * Registers a functional handler with an optional description.
     */
    public ActivityRegistry register(String activityType, String description, ActivityHandler handler) {
        if (activityType == null || activityType.isBlank()) {
            throw new IllegalArgumentException("activityType must not be blank");
        }
        Objects.requireNonNull(handler, "handler must not be null");
        handlers.put(activityType, handler);
        if (description != null && !description.isBlank()) {
            descriptions.put(activityType, description.trim());
        }
        return this;
    }

    /**
     * Scans {@code target} for methods annotated with {@link Activity} and registers them.
     *
     * @param target object containing {@link Activity}-annotated methods
     * @return this registry for fluent chaining
     */
    public ActivityRegistry registerAnnotated(Object target) {
        Objects.requireNonNull(target, "target must not be null");
        for (Method method : target.getClass().getMethods()) {
            Activity annotation = method.getAnnotation(Activity.class);
            if (annotation == null) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length != 1 || !params[0].equals(ActivityContext.class)) {
                throw new IllegalArgumentException(
                        "@Activity method " + method.getName() + " must take a single ActivityContext parameter");
            }
            register(annotation.value(), annotation.description(), ctx -> {
                try {
                    return method.invoke(target, ctx);
                } catch (InvocationTargetException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof Exception ex) {
                        throw ex;
                    }
                    throw new RuntimeException(cause);
                }
            });
        }
        return this;
    }

    public Optional<ActivityHandler> find(String activityType) {
        return Optional.ofNullable(handlers.get(activityType));
    }

    public List<String> registeredTypes() {
        return List.copyOf(handlers.keySet());
    }

    public Map<String, String> registeredDescriptions() {
        return Map.copyOf(descriptions);
    }
}
