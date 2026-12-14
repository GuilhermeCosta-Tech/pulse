package dev.guilhermecosta.pulse.statuspage.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

import dev.guilhermecosta.pulse.incidents.IncidentSummary;
import dev.guilhermecosta.pulse.probing.Availability;
import dev.guilhermecosta.pulse.probing.FailureReason;
import dev.guilhermecosta.pulse.probing.TargetHealth;
import dev.guilhermecosta.pulse.statuspage.internal.StatusSnapshot.Component;
import dev.guilhermecosta.pulse.statuspage.internal.StatusSnapshot.ComponentStatus;
import dev.guilhermecosta.pulse.statuspage.internal.StatusSnapshot.Day;
import dev.guilhermecosta.pulse.statuspage.internal.StatusSnapshot.IncidentEntry;
import dev.guilhermecosta.pulse.statuspage.internal.StatusSnapshot.OverallStatus;

/** Pure function from module query results to a {@link StatusSnapshot}: no I/O, fully unit-testable. */
final class StatusAssembler {

	/** Days below the SLO but at or above this uptime are shown as "minor" rather than "major". */
	static final double MINOR_DAY_THRESHOLD = 0.99;

	private StatusAssembler() {
	}

	record Inputs(
			Instant now,
			List<TargetHealth> targets,
			Map<UUID, Availability> last24h,
			Map<UUID, Availability> history,
			Map<UUID, SortedMap<LocalDate, Availability>> daily,
			Map<UUID, Integer> p95Last24h,
			List<IncidentSummary> incidents) {
	}

	static StatusSnapshot assemble(Inputs in, StatusPageProperties config) {
		Set<UUID> withOpenIncident = in.incidents()
			.stream()
			.filter(IncidentSummary::isOpen)
			.map(IncidentSummary::monitorId)
			.collect(Collectors.toSet());
		var days = dayRange(in.now(), config.historyDays());

		var components = in.targets().stream().map(target -> {
			var history = in.history().getOrDefault(target.monitorId(), Availability.NONE);
			var daily = in.daily().getOrDefault(target.monitorId(), new TreeMap<>());
			return new Component(target.monitorId(), target.name(),
					componentStatus(target, withOpenIncident.contains(target.monitorId())),
					in.last24h().getOrDefault(target.monitorId(), Availability.NONE).ratio(), history.ratio(),
					in.p95Last24h().get(target.monitorId()), errorBudgetRemaining(history, config.sloTarget()),
					days.stream().map(day -> day(day, daily.get(day), config.sloTarget())).toList());
		}).toList();

		var incidents = in.incidents()
			.stream()
			.map(i -> new IncidentEntry(i.id(), i.monitorName(), describe(i.reason()), i.startedAt(), i.resolvedAt(),
					i.duration(in.now())))
			.toList();

		return new StatusSnapshot(in.now(), config.title(), config.sloTarget(), config.historyDays(),
				overall(components), components, incidents);
	}

	/** An open incident wins; failures below the incident threshold show as degraded. */
	static ComponentStatus componentStatus(TargetHealth target, boolean openIncident) {
		if (openIncident) {
			return ComponentStatus.OUTAGE;
		}
		if (target.consecutiveFailures() > 0) {
			return ComponentStatus.DEGRADED;
		}
		return target.lastCheckedAt() == null ? ComponentStatus.UNKNOWN : ComponentStatus.OPERATIONAL;
	}

	static OverallStatus overall(List<Component> components) {
		if (components.isEmpty()) {
			return OverallStatus.NO_COMPONENTS;
		}
		long outages = components.stream().filter(c -> c.status() == ComponentStatus.OUTAGE).count();
		if (outages == components.size()) {
			return OverallStatus.MAJOR_OUTAGE;
		}
		if (outages > 0) {
			return OverallStatus.PARTIAL_OUTAGE;
		}
		if (components.stream().anyMatch(c -> c.status() == ComponentStatus.DEGRADED)) {
			return OverallStatus.DEGRADED;
		}
		if (components.stream().allMatch(c -> c.status() == ComponentStatus.UNKNOWN)) {
			return OverallStatus.UNKNOWN;
		}
		return OverallStatus.ALL_OPERATIONAL;
	}

	/**
	 * Share of the error budget still available: the SLO allows {@code (1 - slo) * checks} failed
	 * probes in the window. 1 = untouched, 0 = exhausted, negative = overspent.
	 */
	static Double errorBudgetRemaining(Availability availability, double sloTarget) {
		if (availability.checks() == 0) {
			return null;
		}
		double allowedFailures = (1 - sloTarget) * availability.checks();
		return 1 - availability.downChecks() / allowedFailures;
	}

	static Day day(LocalDate date, Availability availability, double sloTarget) {
		if (availability == null || availability.checks() == 0) {
			return new Day(date, null, Day.Level.NO_DATA);
		}
		double uptime = availability.ratio();
		var level = uptime >= sloTarget ? Day.Level.GOOD
				: uptime >= MINOR_DAY_THRESHOLD ? Day.Level.MINOR : Day.Level.MAJOR;
		return new Day(date, uptime, level);
	}

	/** The last {@code count} UTC days, oldest first, ending today. */
	static List<LocalDate> dayRange(Instant now, int count) {
		var today = LocalDate.ofInstant(now, ZoneOffset.UTC);
		var range = new ArrayList<LocalDate>(count);
		for (int i = count - 1; i >= 0; i--) {
			range.add(today.minusDays(i));
		}
		return range;
	}

	static Instant historyStart(Instant now, int historyDays) {
		return dayRange(now, historyDays).getFirst().atStartOfDay(ZoneOffset.UTC).toInstant();
	}

	static Instant last24hStart(Instant now) {
		return now.minus(Duration.ofHours(24));
	}

	private static String describe(FailureReason reason) {
		return switch (reason) {
			case UNEXPECTED_STATUS -> "Unexpected response";
			case TIMEOUT -> "Timeout";
			case CONNECTION_ERROR -> "Connection error";
			case BLOCKED_TARGET -> "Blocked target";
		};
	}

}
