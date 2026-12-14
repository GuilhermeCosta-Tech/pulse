package dev.guilhermecosta.pulse.probing;

/** Why a probe considered its target down. */
public enum FailureReason {

	/** A response arrived, but with a status other than the expected one. */
	UNEXPECTED_STATUS,

	/** No response within the monitor's timeout. */
	TIMEOUT,

	/** DNS failure, connection refused/reset, TLS error, etc. */
	CONNECTION_ERROR,

	/** The target resolves to an address Pulse refuses to call (SSRF protection). */
	BLOCKED_TARGET

}
