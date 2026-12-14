package dev.guilhermecosta.pulse.notifications.internal;

import java.time.Duration;

/** A delivery attempt failed. The message must be safe to store and log (no tokens). */
class NotificationException extends Exception {

	private final boolean permanent;
	private final Duration retryAfter;

	private NotificationException(String message, boolean permanent, Duration retryAfter) {
		super(message, null, false, false); // no cause/stack: causes may carry URLs containing tokens
		this.permanent = permanent;
		this.retryAfter = retryAfter;
	}

	/** Transient failure (network error, 5xx): retry with backoff. */
	static NotificationException retryable(String message) {
		return new NotificationException(message, false, null);
	}

	/** Rate limited: retry no sooner than {@code retryAfter}. */
	static NotificationException rateLimited(String message, Duration retryAfter) {
		return new NotificationException(message, false, retryAfter);
	}

	/** Retrying cannot help (bad token, unknown chat): give up immediately. */
	static NotificationException permanent(String message) {
		return new NotificationException(message, true, null);
	}

	boolean isPermanent() {
		return permanent;
	}

	/** Minimum wait requested by the channel, or {@code null}. */
	Duration retryAfter() {
		return retryAfter;
	}

}
