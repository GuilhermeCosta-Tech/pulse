package dev.guilhermecosta.pulse.notifications.internal;

import java.util.List;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import dev.guilhermecosta.pulse.RetryableListenerFailure;
import dev.guilhermecosta.pulse.incidents.IncidentOpened;
import dev.guilhermecosta.pulse.incidents.IncidentResolved;
import dev.guilhermecosta.pulse.notifications.internal.DeliveryService.Result;

/**
 * Sends incident alerts to every active channel.
 *
 * <p>Unlike other listeners this one is deliberately <em>not</em> transactional: a slow chat API
 * must not hold a database connection, and each delivery step commits on its own (see
 * {@link DeliveryRepository}). The event publication is still tracked by the registry: if any
 * channel is not done, the listener throws, the publication is marked failed and is resubmitted
 * later; channels already delivered are skipped on the next run.
 */
@Component
class IncidentAlertListener {

	private final DeliveryService deliveries;
	private final List<Notifier> notifiers;

	IncidentAlertListener(DeliveryService deliveries, List<Notifier> notifiers) {
		this.deliveries = deliveries;
		this.notifiers = notifiers;
	}

	@Async
	@TransactionalEventListener
	void on(IncidentOpened event) {
		deliver(Alert.of(event));
	}

	@Async
	@TransactionalEventListener
	void on(IncidentResolved event) {
		deliver(Alert.of(event));
	}

	private void deliver(Alert alert) {
		var pending = notifiers.stream()
			.filter(notifier -> deliveries.deliver(alert, notifier) == Result.RETRY_LATER)
			.map(Notifier::channel)
			.toList();
		if (!pending.isEmpty()) {
			throw new DeliveryPendingException(alert, pending);
		}
	}

	/** Signals the event registry to keep the publication incomplete so it gets resubmitted. */
	static class DeliveryPendingException extends RuntimeException implements RetryableListenerFailure {

		DeliveryPendingException(Alert alert, List<String> channels) {
			super("Notification for incident " + alert.incidentId() + " (" + alert.transition()
					+ ") pending on " + channels, null, false, false);
		}

	}

}
