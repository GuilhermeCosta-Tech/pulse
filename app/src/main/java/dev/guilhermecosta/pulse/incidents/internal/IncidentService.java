package dev.guilhermecosta.pulse.incidents.internal;

import java.time.Clock;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.guilhermecosta.pulse.incidents.IncidentOpened;
import dev.guilhermecosta.pulse.incidents.IncidentResolved;
import dev.guilhermecosta.pulse.incidents.internal.Incident.Resolution;
import dev.guilhermecosta.pulse.monitors.MonitorDeleted;
import dev.guilhermecosta.pulse.probing.ProbeFailed;
import dev.guilhermecosta.pulse.probing.ProbeRecovered;

/**
 * Incident lifecycle: {@code OPEN} after N consecutive failures, {@code RESOLVED} on recovery.
 *
 * <p>Invoked by {@link IncidentEventsListener} asynchronously, with at-least-once delivery.
 * Correctness under redelivery, reordering and concurrent processing comes from
 * {@link IncidentRepository#acceptObservation} (per-monitor lock + "newer than last applied" check)
 * and the unique index allowing one open incident per monitor.
 */
@Service
@Transactional
class IncidentService {

	private static final Logger log = LoggerFactory.getLogger(IncidentService.class);

	private final IncidentRepository incidents;
	private final ApplicationEventPublisher events;
	private final Clock clock;
	private final int failureThreshold;

	IncidentService(IncidentRepository incidents, ApplicationEventPublisher events, Clock clock,
			IncidentsProperties properties) {
		this.incidents = incidents;
		this.events = events;
		this.clock = clock;
		this.failureThreshold = properties.failureThreshold();
	}

	void onProbeFailed(ProbeFailed event) {
		if (!incidents.acceptObservation(event.monitorId(), event.checkedAt())) {
			log.debug("Ignored stale ProbeFailed for {} at {}", event.monitorId(), event.checkedAt());
			return;
		}
		if (event.consecutiveFailures() < failureThreshold || incidents.findOpen(event.monitorId()).isPresent()) {
			return;
		}
		var incident = new Incident(UUID.randomUUID(), event.monitorId(), event.monitorName(), event.url(),
				event.failingSince(), event.checkedAt(), null, null, event.reason(), event.detail());
		incidents.insert(incident);
		events.publishEvent(new IncidentOpened(incident.id(), incident.monitorId(), incident.monitorName(),
				incident.url(), incident.startedAt(), incident.openedAt(), incident.failureReason(),
				incident.failureDetail()));
		log.info("Incident {} opened for monitor {} after {} failures", incident.id(), event.monitorId(),
				event.consecutiveFailures());
	}

	void onProbeRecovered(ProbeRecovered event) {
		if (!incidents.acceptObservation(event.monitorId(), event.checkedAt())) {
			log.debug("Ignored stale ProbeRecovered for {} at {}", event.monitorId(), event.checkedAt());
			return;
		}
		incidents.findOpen(event.monitorId()).ifPresent(incident -> {
			incidents.resolve(incident.id(), event.checkedAt(), Resolution.RECOVERED);
			events.publishEvent(new IncidentResolved(incident.id(), incident.monitorId(), incident.monitorName(),
					incident.url(), incident.startedAt(), event.checkedAt()));
			log.info("Incident {} resolved for monitor {}", incident.id(), event.monitorId());
		});
	}

	/** Closes an open incident without notifying anyone: nobody needs a "recovered" alert for a deleted monitor. */
	void onMonitorDeleted(MonitorDeleted event) {
		incidents.rejectFutureObservations(event.monitorId());
		incidents.findOpen(event.monitorId())
			.ifPresent(incident -> incidents.resolve(incident.id(), clock.instant(), Resolution.MONITOR_DELETED));
	}

}
