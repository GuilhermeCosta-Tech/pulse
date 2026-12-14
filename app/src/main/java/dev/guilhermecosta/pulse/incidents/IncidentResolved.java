package dev.guilhermecosta.pulse.incidents;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** Published when a monitor recovers. Not published when an incident closes because its monitor was deleted. */
public record IncidentResolved(
		UUID incidentId,
		UUID monitorId,
		String monitorName,
		String url,
		Instant startedAt,
		Instant resolvedAt) {

	public Duration downtime() {
		return Duration.between(startedAt, resolvedAt);
	}

}
