package dev.guilhermecosta.pulse.probing;

import java.time.Instant;
import java.util.UUID;

/**
 * Published for every failed probe. Healthy probes publish nothing, so in steady state the outbox
 * stays nearly empty.
 *
 * @param checkedAt           when this probe ran; consumers use it to discard stale events
 * @param failingSince        when the current run of consecutive failures started
 * @param consecutiveFailures failures in a row including this one (1 for the first failure)
 */
public record ProbeFailed(
		UUID monitorId,
		String monitorName,
		String url,
		Instant checkedAt,
		Instant failingSince,
		int consecutiveFailures,
		FailureReason reason,
		Integer statusCode,
		String detail) {
}
