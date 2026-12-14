package dev.guilhermecosta.pulse.probing.internal;

import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.guilhermecosta.pulse.probing.ProbeFailed;
import dev.guilhermecosta.pulse.probing.ProbeRecovered;
import dev.guilhermecosta.pulse.probing.internal.ProbeResult.Outcome;

/**
 * Records a probe result and derives health transitions from it.
 *
 * <p>Everything happens in one transaction: the result row, its hourly rollup, the updated health
 * state and the published event (stored in the outbox) commit or roll back together.
 */
@Service
class ProbeRecorder {

	private final CheckResultRepository results;
	private final StatisticsRepository statistics;
	private final ProbeTargetRepository targets;
	private final ApplicationEventPublisher events;

	ProbeRecorder(CheckResultRepository results, StatisticsRepository statistics, ProbeTargetRepository targets,
			ApplicationEventPublisher events) {
		this.results = results;
		this.statistics = statistics;
		this.targets = targets;
		this.events = events;
	}

	@Transactional
	void record(UUID monitorId, ProbeResult result) {
		results.save(monitorId, result);
		statistics.addToRollup(monitorId, result);

		var state = targets.lockHealthState(monitorId).orElse(null);
		if (state == null || state.deleted()) {
			return; // monitor deleted while the probe was in flight: keep the result, emit nothing
		}
		if (state.lastCheckedAt() != null && !result.checkedAt().isAfter(state.lastCheckedAt())) {
			return; // an older result finishing late must not overwrite newer health state
		}

		if (result.outcome() == Outcome.UP) {
			targets.updateHealthState(monitorId, 0, null, result.checkedAt());
			if (state.consecutiveFailures() > 0) {
				events.publishEvent(new ProbeRecovered(monitorId, result.checkedAt(), state.failingSince(),
						state.consecutiveFailures()));
			}
			return;
		}

		int failures = state.consecutiveFailures() + 1;
		var failingSince = state.failingSince() != null ? state.failingSince() : result.checkedAt();
		targets.updateHealthState(monitorId, failures, failingSince, result.checkedAt());
		events.publishEvent(new ProbeFailed(monitorId, state.name(), state.url(), result.checkedAt(), failingSince,
				failures, result.failureReason(), result.statusCode(), result.errorDetail()));
	}

}
