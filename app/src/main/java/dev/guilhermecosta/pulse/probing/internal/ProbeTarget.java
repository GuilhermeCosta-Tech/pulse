package dev.guilhermecosta.pulse.probing.internal;

import java.time.Instant;
import java.util.UUID;

import dev.guilhermecosta.pulse.monitors.ProbeMethod;

/**
 * A target claimed for probing: everything needed to execute one probe.
 *
 * @param dueAt when the probe should have started; how far behind that it runs is Pulse's own SLI
 */
record ProbeTarget(UUID monitorId, String url, ProbeMethod method, int expectedStatus, int timeoutMs,
		Instant dueAt) {
}
