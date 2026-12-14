/**
 * Incidents: turns probe observations into incidents.
 *
 * <p>An incident opens when a monitor fails {@code pulse.incidents.failure-threshold} times in a
 * row (a single blip does not page anyone) and resolves on the first successful probe.
 * Public API: {@link dev.guilhermecosta.pulse.incidents.IncidentOpened} and
 * {@link dev.guilhermecosta.pulse.incidents.IncidentResolved}.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Incidents")
package dev.guilhermecosta.pulse.incidents;
