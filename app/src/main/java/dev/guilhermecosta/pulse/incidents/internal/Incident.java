package dev.guilhermecosta.pulse.incidents.internal;

import java.time.Instant;
import java.util.UUID;

import dev.guilhermecosta.pulse.probing.FailureReason;

record Incident(
		UUID id,
		UUID monitorId,
		String monitorName,
		String url,
		Instant startedAt,
		Instant openedAt,
		Instant resolvedAt,
		Resolution resolution,
		FailureReason failureReason,
		String failureDetail) {

	enum Resolution {
		/** The monitor succeeded again. */
		RECOVERED,
		/** The monitor was deleted while the incident was open. */
		MONITOR_DELETED
	}

	boolean isOpen() {
		return resolvedAt == null;
	}

}
