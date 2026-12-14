package dev.guilhermecosta.pulse.incidents;

import java.time.Instant;
import java.util.List;

/** Read-only query API of the incidents module, for reporting (e.g. the status page). */
public interface IncidentHistory {

	/**
	 * Incidents still open, or opened or resolved since {@code since}, most recently opened first.
	 */
	List<IncidentSummary> openOrActiveSince(Instant since, int limit);

}
