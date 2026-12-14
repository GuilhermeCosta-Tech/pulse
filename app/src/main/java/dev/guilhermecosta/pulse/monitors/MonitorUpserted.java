package dev.guilhermecosta.pulse.monitors;

import java.util.UUID;

/**
 * Published when a monitor is created or updated. Carries a full snapshot so consumers can
 * maintain their own read model without calling back into this module.
 *
 * @param version aggregate version; consumers must ignore events older than what they have seen
 */
public record MonitorUpserted(
		UUID monitorId,
		String name,
		String url,
		ProbeMethod method,
		int expectedStatus,
		int intervalSeconds,
		int timeoutMs,
		boolean enabled,
		long version) {
}
