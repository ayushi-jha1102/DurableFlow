package io.durableflow.chaos.fault;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Composes two or more {@link FaultInjector}s in a single chaos run and heals them in reverse order.
 */
public final class CompoundFaultInjector implements FaultInjector {

    private final List<FaultInjector> injectors;

    public CompoundFaultInjector(List<FaultInjector> injectors) {
        Objects.requireNonNull(injectors, "injectors must not be null");
        if (injectors.size() < 2) {
            throw new IllegalArgumentException("CompoundFaultInjector requires at least 2 injectors");
        }
        this.injectors = List.copyOf(injectors);
    }

    @Override
    public String name() {
        return "compound(" + String.join("+", injectors.stream().map(FaultInjector::name).toList()) + ")";
    }

    @Override
    public void inject(FaultContext ctx) {
        for (FaultInjector injector : injectors) {
            injector.inject(ctx);
        }
    }

    @Override
    public void heal(FaultContext ctx) {
        List<FaultInjector> reversed = new ArrayList<>(injectors);
        Collections.reverse(reversed);
        for (FaultInjector injector : reversed) {
            injector.heal(ctx);
        }
    }
}
