package dev.guilhermecosta.pulse.probing;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.UUID;

/** Read-only query API of the probing module, for reporting (e.g. the status page). */
public interface ProbingStatistics {

	/** Enabled, non-deleted monitors with their current health, ordered by name. */
	List<TargetHealth> activeTargets();

	/** Availability per monitor since {@code since} (hour granularity). Monitors without data are absent. */
	Map<UUID, Availability> availabilitySince(Instant since);

	/** Availability per monitor and UTC day since {@code since} (day granularity). */
	Map<UUID, SortedMap<LocalDate, Availability>> dailyAvailabilitySince(Instant since);

	/** 95th percentile latency (ms) of successful probes per monitor since {@code since}; keep the window short. */
	Map<UUID, Integer> p95LatencyMsSince(Instant since);

}
