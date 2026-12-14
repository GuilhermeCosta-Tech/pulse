package dev.guilhermecosta.pulse.probing.internal;

import java.time.Instant;

/**
 * Result of a single probe.
 *
 * @param statusCode   HTTP status, or {@code null} if no response was received
 * @param latencyMs    time until the response headers arrived, or until the probe failed
 * @param errorDetail  short, non-sensitive description of the failure, or {@code null}
 */
record ProbeResult(
		Instant checkedAt,
		Outcome outcome,
		FailureReason failureReason,
		Integer statusCode,
		int latencyMs,
		String errorDetail) {

	enum Outcome {
		UP, DOWN
	}

	enum FailureReason {
		/** A response arrived, but with a status other than the expected one. */
		UNEXPECTED_STATUS,
		/** No response within the monitor's timeout. */
		TIMEOUT,
		/** DNS failure, connection refused/reset, TLS error, etc. */
		CONNECTION_ERROR,
		/** The target resolves to an address Pulse refuses to call (SSRF protection). */
		BLOCKED_TARGET
	}

	static final int MAX_ERROR_DETAIL_LENGTH = 512;

	static ProbeResult up(Instant checkedAt, int statusCode, int latencyMs) {
		return new ProbeResult(checkedAt, Outcome.UP, null, statusCode, latencyMs, null);
	}

	static ProbeResult down(Instant checkedAt, FailureReason reason, Integer statusCode, int latencyMs,
			String detail) {
		return new ProbeResult(checkedAt, Outcome.DOWN, reason, statusCode, latencyMs, truncate(detail));
	}

	private static String truncate(String detail) {
		if (detail == null || detail.length() <= MAX_ERROR_DETAIL_LENGTH) {
			return detail;
		}
		return detail.substring(0, MAX_ERROR_DETAIL_LENGTH);
	}

}
