package io.durableflow.chaos.fault;

/**
 * Reversible fault injector that disrupts a component during a chaos run and heals it before verification.
 */
public interface FaultInjector {

    /**
     * Canonical fault name used in CLI flags, fault plans, and reports.
     */
    String name();

    /**
     * Injects the fault. Must be a no-op (logging only) when {@code ctx.dryRun()} is {@code true}.
     */
    void inject(FaultContext ctx);

    /**
     * Reverses the fault and restores normal operation. Must always be safe to call even if {@code inject} partially failed.
     */
    void heal(FaultContext ctx);
}
