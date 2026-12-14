package dev.guilhermecosta.pulse.incidents;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import dev.guilhermecosta.pulse.probing.FailureReason;

/**
 * @param resolvedAt {@code null} while the incident is open
 */
public record IncidentSummary(
		UUID id,
		UUID monitorId,
		String monitorName,
		Instant startedAt,
		Instant resolvedAt,
		FailureReason reason) {

	public boolean isOpen() {
		return resolvedAt == null;
	}

	/** Downtime so far for open incidents, total downtime for resolved ones. */
	public Duration duration(Instant now) {
		return Duration.between(startedAt, isOpen() ? now : resolvedAt);
	}

}
