package dev.guilhermecosta.pulse.monitors.internal;

import java.time.Instant;
import java.util.UUID;

import dev.guilhermecosta.pulse.monitors.ProbeMethod;

record MonitorResponse(
		UUID id,
		String name,
		String url,
		ProbeMethod method,
		int expectedStatus,
		int intervalSeconds,
		int timeoutMs,
		boolean enabled,
		Instant createdAt,
		Instant updatedAt,
		long version) {

	static MonitorResponse from(Monitor m) {
		return new MonitorResponse(m.id(), m.name(), m.url(), m.method(), m.expectedStatus(), m.intervalSeconds(),
				m.timeoutMs(), m.enabled(), m.createdAt(), m.updatedAt(), m.version());
	}

}
