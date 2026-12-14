package dev.guilhermecosta.pulse.incidents.internal;

import java.time.Instant;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.guilhermecosta.pulse.incidents.IncidentHistory;
import dev.guilhermecosta.pulse.incidents.IncidentSummary;

@Service
@Transactional(readOnly = true)
class JdbcIncidentHistory implements IncidentHistory {

	private final IncidentRepository incidents;

	JdbcIncidentHistory(IncidentRepository incidents) {
		this.incidents = incidents;
	}

	@Override
	public List<IncidentSummary> openOrActiveSince(Instant since, int limit) {
		return incidents.findOpenOrActiveSince(since, limit)
			.stream()
			.filter(incident -> incident.resolution() != Incident.Resolution.MONITOR_DELETED)
			.map(i -> new IncidentSummary(i.id(), i.monitorId(), i.monitorName(), i.startedAt(), i.resolvedAt(),
					i.failureReason()))
			.toList();
	}

}
