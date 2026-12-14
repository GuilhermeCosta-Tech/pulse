package dev.guilhermecosta.pulse;

/**
 * Marks an exception a listener throws on purpose to leave its event publication incomplete, so it
 * gets resubmitted later (e.g. a notification channel is backing off). Such failures are expected
 * and logged as a one-line warning instead of an "unexpected exception" with a stack trace.
 */
public interface RetryableListenerFailure {
}
