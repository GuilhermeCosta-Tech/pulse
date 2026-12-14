/**
 * Monitors: the definitions of what Pulse should probe.
 *
 * <p>Public API: {@link dev.guilhermecosta.pulse.monitors.MonitorUpserted},
 * {@link dev.guilhermecosta.pulse.monitors.MonitorDeleted} and
 * {@link dev.guilhermecosta.pulse.monitors.ProbeMethod}. Other modules learn about monitors only
 * through these events; everything in {@code internal} is private to this module.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Monitors")
package dev.guilhermecosta.pulse.monitors;
