package dev.guilhermecosta.pulse.notifications.internal;

import java.time.Clock;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import dev.guilhermecosta.pulse.notifications.internal.DeliveryRepository.Key;
import dev.guilhermecosta.pulse.notifications.internal.DeliveryRepository.Status;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Delivers one alert to one channel at most once per successful send, with retries.
 *
 * <ul>
 * <li><b>Dedupe:</b> a delivery already {@code SENT} is never sent again, however often the event is
 * redelivered.</li>
 * <li><b>Concurrency:</b> only the worker that wins the claim sends; others back off.</li>
 * <li><b>Backoff:</b> exponential from {@code initialBackoff}, capped at {@code maxBackoff}, honouring
 * the channel's {@code retry_after} when given.</li>
 * <li><b>Give up:</b> after {@code maxAttempts}, or immediately on a permanent error.</li>
 * </ul>
 *
 * <p>Residual risk: if the process dies after the channel accepted a message but before it is marked
 * {@code SENT}, the lease expires and the message is sent again. Chat APIs offer no idempotency key,
 * so this narrow window is accepted rather than risking a lost alert.
 */
@Service
class DeliveryService {

	private static final Logger log = LoggerFactory.getLogger(DeliveryService.class);

	enum Result {
		/** Sent now or earlier, or abandoned: nothing left to do. */
		DONE,
		/** Not delivered yet (failed, backing off, or owned by another worker): try again later. */
		RETRY_LATER
	}

	private final DeliveryRepository deliveries;
	private final Clock clock;
	private final MeterRegistry meters;
	private final NotificationsProperties.Delivery config;

	DeliveryService(DeliveryRepository deliveries, Clock clock, MeterRegistry meters,
			NotificationsProperties properties) {
		this.deliveries = deliveries;
		this.clock = clock;
		this.meters = meters;
		this.config = properties.delivery();
	}

	Result deliver(Alert alert, Notifier notifier) {
		var key = new Key(alert.incidentId(), alert.transition(), notifier.channel());
		var now = clock.instant();
		deliveries.createIfAbsent(key, now);

		var attempt = deliveries.claim(key, now, now.plus(config.lease()));
		if (attempt.isEmpty()) {
			var status = deliveries.status(key).orElseThrow();
			return status == Status.SENT || status == Status.ABANDONED ? Result.DONE : Result.RETRY_LATER;
		}

		try {
			notifier.send(alert);
			deliveries.markSent(key, clock.instant());
			count(key, "sent");
			return Result.DONE;
		}
		catch (NotificationException ex) {
			return handleFailure(key, attempt.get(), ex);
		}
	}

	private Result handleFailure(Key key, int attempt, NotificationException ex) {
		if (ex.isPermanent() || attempt >= config.maxAttempts()) {
			deliveries.abandon(key, ex.getMessage());
			count(key, "abandoned");
			log.error("Abandoned {} notification for incident {} via {} after {} attempt(s): {}", key.transition(),
					key.incidentId(), key.channel(), attempt, ex.getMessage());
			return Result.DONE;
		}
		var delay = backoff(attempt);
		if (ex.retryAfter() != null && ex.retryAfter().compareTo(delay) > 0) {
			delay = ex.retryAfter();
		}
		count(key, "retried");
		deliveries.scheduleRetry(key, clock.instant().plus(delay), ex.getMessage());
		log.warn("Notification for incident {} via {} failed (attempt {}), retrying in {}: {}", key.incidentId(),
				key.channel(), attempt, delay, ex.getMessage());
		return Result.RETRY_LATER;
	}

	private void count(Key key, String result) {
		Counter.builder("pulse.notifications")
			.description("Notification delivery attempts by outcome; any 'abandoned' is a lost alert")
			.tag("channel", key.channel())
			.tag("result", result)
			.register(meters)
			.increment();
	}

	/** {@code initialBackoff * 2^(attempt-1)}, capped at {@code maxBackoff}. */
	Duration backoff(int attempt) {
		var delay = config.initialBackoff().multipliedBy(1L << Math.min(attempt - 1, 20));
		return delay.compareTo(config.maxBackoff()) > 0 ? config.maxBackoff() : delay;
	}

}
