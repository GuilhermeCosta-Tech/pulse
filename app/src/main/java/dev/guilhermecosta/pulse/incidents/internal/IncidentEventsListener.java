package dev.guilhermecosta.pulse.incidents.internal;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import dev.guilhermecosta.pulse.monitors.MonitorDeleted;
import dev.guilhermecosta.pulse.probing.ProbeFailed;
import dev.guilhermecosta.pulse.probing.ProbeRecovered;

/**
 * Event adapter: async, after-commit, transactional and tracked by the event publication registry
 * (completed only if the handler succeeds). The incident logic itself lives in {@link IncidentService}.
 */
@Component
class IncidentEventsListener {

	private final IncidentService incidents;

	IncidentEventsListener(IncidentService incidents) {
		this.incidents = incidents;
	}

	@ApplicationModuleListener
	void on(ProbeFailed event) {
		incidents.onProbeFailed(event);
	}

	@ApplicationModuleListener
	void on(ProbeRecovered event) {
		incidents.onProbeRecovered(event);
	}

	@ApplicationModuleListener
	void on(MonitorDeleted event) {
		incidents.onMonitorDeleted(event);
	}

}
