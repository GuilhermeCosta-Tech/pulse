package dev.guilhermecosta.pulse.notifications.internal;

/** A notification channel. Implementations must not leak secrets (tokens, URLs with tokens) in exceptions. */
interface Notifier {

	/** Stable identifier, stored with each delivery (e.g. {@code telegram}). */
	String channel();

	void send(Alert alert) throws NotificationException;

}
