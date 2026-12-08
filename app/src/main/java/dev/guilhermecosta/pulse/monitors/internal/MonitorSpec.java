package dev.guilhermecosta.pulse.monitors.internal;

import dev.guilhermecosta.pulse.monitors.ProbeMethod;

/** Validated, user-editable attributes of a monitor. */
record MonitorSpec(
		String name,
		String url,
		ProbeMethod method,
		int expectedStatus,
		int intervalSeconds,
		int timeoutMs,
		boolean enabled) {
}
