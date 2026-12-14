package dev.guilhermecosta.pulse.probing.internal;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import dev.guilhermecosta.pulse.monitors.MonitorDeleted;
import dev.guilhermecosta.pulse.monitors.MonitorUpserted;

/**
 * Keeps the probing read model in sync with the monitors module.
 *
 * <p>{@link ApplicationModuleListener} runs after the publishing transaction commits, asynchronously
 * and in its own transaction. The publication is tracked in the event registry and only marked
 * complete when this method succeeds, so delivery is at-least-once; the repository's version check
 * makes reprocessing harmless.
 */
@Component
class MonitorEventsListener {

	private static final Logger log = LoggerFactory.getLogger(MonitorEventsListener.class);

	private final ProbeTargetRepository targets;
	private final Clock clock;

	MonitorEventsListener(ProbeTargetRepository targets, Clock clock) {
		this.targets = targets;
		this.clock = clock;
	}

	@ApplicationModuleListener
	void on(MonitorUpserted event) {
		if (!targets.upsert(event, clock.instant())) {
			log.debug("Ignored stale MonitorUpserted for {} (version {})", event.monitorId(), event.version());
		}
	}

	@ApplicationModuleListener
	void on(MonitorDeleted event) {
		if (!targets.markDeleted(event, clock.instant())) {
			log.debug("Ignored stale MonitorDeleted for {} (version {})", event.monitorId(), event.version());
		}
	}

}
