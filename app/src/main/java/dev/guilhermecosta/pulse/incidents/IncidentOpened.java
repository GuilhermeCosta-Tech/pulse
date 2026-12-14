package dev.guilhermecosta.pulse.incidents;

import java.time.Instant;
import java.util.UUID;

import dev.guilhermecosta.pulse.probing.FailureReason;

/**
 * @param startedAt when the monitor started failing
 * @param openedAt  when the failure threshold was reached and the incident opened
 */
public record IncidentOpened(
		UUID incidentId,
		UUID monitorId,
		String monitorName,
		String url,
		Instant startedAt,
		Instant openedAt,
		FailureReason reason,
		String detail) {
}
