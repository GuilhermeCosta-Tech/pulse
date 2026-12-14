package dev.guilhermecosta.pulse.probing.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.guilhermecosta.pulse.probing.Availability;
import dev.guilhermecosta.pulse.probing.ProbingStatistics;
import dev.guilhermecosta.pulse.probing.TargetHealth;

@Service
@Transactional(readOnly = true)
class JdbcProbingStatistics implements ProbingStatistics {

	private final StatisticsRepository statistics;

	JdbcProbingStatistics(StatisticsRepository statistics) {
		this.statistics = statistics;
	}

	@Override
	public List<TargetHealth> activeTargets() {
		return statistics.activeTargets();
	}

	@Override
	public Map<UUID, Availability> availabilitySince(Instant since) {
		return statistics.availabilitySince(since)
			.stream()
			.collect(Collectors.toMap(StatisticsRepository.MonitorAvailability::monitorId,
					StatisticsRepository.MonitorAvailability::availability));
	}

	@Override
	public Map<UUID, SortedMap<LocalDate, Availability>> dailyAvailabilitySince(Instant since) {
		var result = new HashMap<UUID, SortedMap<LocalDate, Availability>>();
		for (var row : statistics.dailyAvailabilitySince(since)) {
			result.computeIfAbsent(row.monitorId(), id -> new TreeMap<>()).put(row.day(), row.availability());
		}
		return result;
	}

	@Override
	public Map<UUID, Integer> p95LatencyMsSince(Instant since) {
		return statistics.p95LatencySince(since)
			.stream()
			.collect(Collectors.toMap(StatisticsRepository.MonitorLatency::monitorId,
					StatisticsRepository.MonitorLatency::p95Ms));
	}

}
