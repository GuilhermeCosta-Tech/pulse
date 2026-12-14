package dev.guilhermecosta.pulse.notifications.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import dev.guilhermecosta.pulse.incidents.IncidentOpened;
import dev.guilhermecosta.pulse.incidents.IncidentResolved;

/** Channel-neutral content of a notification. Each {@link Notifier} decides how to render it. */
record Alert(
		UUID incidentId,
		Transition transition,
		String monitorName,
		String url,
		Instant startedAt,
		Instant occurredAt,
		String reason,
		String detail) {

	enum Transition {
		OPENED, RESOLVED
	}

	static Alert of(IncidentOpened e) {
		return new Alert(e.incidentId(), Transition.OPENED, e.monitorName(), e.url(), e.startedAt(), e.openedAt(),
				e.reason().name(), e.detail());
	}

	static Alert of(IncidentResolved e) {
		return new Alert(e.incidentId(), Transition.RESOLVED, e.monitorName(), e.url(), e.startedAt(),
				e.resolvedAt(), null, null);
	}

	Duration downtime() {
		return Duration.between(startedAt, occurredAt);
	}

	/** Human-friendly duration, e.g. {@code 1h 4m} or {@code 42s}. */
	String downtimeText() {
		var d = downtime();
		if (d.toHours() > 0) {
			return d.toHours() + "h " + d.toMinutesPart() + "m";
		}
		if (d.toMinutes() > 0) {
			return d.toMinutes() + "m " + d.toSecondsPart() + "s";
		}
		return Math.max(0, d.toSeconds()) + "s";
	}

}
