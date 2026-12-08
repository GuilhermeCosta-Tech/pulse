/**
 * Probing: schedules and executes HTTP probes and records their results.
 *
 * <p>Keeps its own read model of monitors ({@code probe_target}), fed by events from the
 * {@code monitors} module, so probing never queries another module's tables.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Probing")
package dev.guilhermecosta.pulse.probing;
