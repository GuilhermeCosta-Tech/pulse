package dev.guilhermecosta.pulse.statuspage.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import dev.guilhermecosta.pulse.incidents.IncidentSummary;
import dev.guilhermecosta.pulse.probing.Availability;
import dev.guilhermecosta.pulse.probing.FailureReason;
import dev.guilhermecosta.pulse.probing.TargetHealth;
import dev.guilhermecosta.pulse.statuspage.internal.StatusAssembler.Inputs;
import dev.guilhermecosta.pulse.statuspage.internal.StatusSnapshot.ComponentStatus;
import dev.guilhermecosta.pulse.statuspage.internal.StatusSnapshot.Day;
import dev.guilhermecosta.pulse.statuspage.internal.StatusSnapshot.OverallStatus;

class StatusAssemblerTest {

	private static final Instant NOW = Instant.parse("2026-03-10T12:00:00Z");

	private static final StatusPageProperties CONFIG = new StatusPageProperties("Status", 0.999, 30,
			Duration.ofSeconds(15));

	@Test
	void openIncidentWinsOverEverythingElse() {
		var target = target("API", 5, NOW);
		assertThat(StatusAssembler.componentStatus(target, true)).isEqualTo(ComponentStatus.OUTAGE);
		assertThat(StatusAssembler.componentStatus(target, false)).isEqualTo(ComponentStatus.DEGRADED);
		assertThat(StatusAssembler.componentStatus(target("API", 0, NOW), false))
			.isEqualTo(ComponentStatus.OPERATIONAL);
		assertThat(StatusAssembler.componentStatus(target("API", 0, null), false)).isEqualTo(ComponentStatus.UNKNOWN);
	}

	@Test
	void overallStatusReflectsTheWorstComponent() {
		assertThat(overallOf()).isEqualTo(OverallStatus.NO_COMPONENTS);
		assertThat(overallOf(ComponentStatus.OPERATIONAL, ComponentStatus.OPERATIONAL))
			.isEqualTo(OverallStatus.ALL_OPERATIONAL);
		assertThat(overallOf(ComponentStatus.OPERATIONAL, ComponentStatus.UNKNOWN))
			.isEqualTo(OverallStatus.ALL_OPERATIONAL);
		assertThat(overallOf(ComponentStatus.UNKNOWN, ComponentStatus.UNKNOWN)).isEqualTo(OverallStatus.UNKNOWN);
		assertThat(overallOf(ComponentStatus.OPERATIONAL, ComponentStatus.DEGRADED))
			.isEqualTo(OverallStatus.DEGRADED);
		assertThat(overallOf(ComponentStatus.DEGRADED, ComponentStatus.OUTAGE))
			.isEqualTo(OverallStatus.PARTIAL_OUTAGE);
		assertThat(overallOf(ComponentStatus.OUTAGE, ComponentStatus.OUTAGE)).isEqualTo(OverallStatus.MAJOR_OUTAGE);
	}

	@ParameterizedTest(name = "{0} checks, {1} up, SLO {2} -> {3}")
	@CsvSource({
			"10000, 10000, 0.999, 1.0", // nothing spent
			"10000,  9995, 0.999, 0.5", // 5 of 10 allowed failures
			"10000,  9990, 0.999, 0.0", // exactly exhausted
			"10000,  9980, 0.999, -1.0", // overspent by 100%
			" 1000,   990, 0.99,  0.0" })
	void errorBudget(long checks, long up, double slo, double expected) {
		assertThat(StatusAssembler.errorBudgetRemaining(new Availability(checks, up), slo)).isCloseTo(expected,
				within(1e-9));
	}

	@Test
	void errorBudgetIsUnknownWithoutData() {
		assertThat(StatusAssembler.errorBudgetRemaining(Availability.NONE, 0.999)).isNull();
	}

	@Test
	void dailyBarsAreGradedAgainstTheSlo() {
		var day = LocalDate.of(2026, 3, 1);
		assertThat(StatusAssembler.day(day, null, 0.999).level()).isEqualTo(Day.Level.NO_DATA);
		assertThat(StatusAssembler.day(day, new Availability(1000, 1000), 0.999).level()).isEqualTo(Day.Level.GOOD);
		assertThat(StatusAssembler.day(day, new Availability(1000, 995), 0.999).level()).isEqualTo(Day.Level.MINOR);
		assertThat(StatusAssembler.day(day, new Availability(1000, 900), 0.999).level()).isEqualTo(Day.Level.MAJOR);
	}

	@Test
	void dayRangeEndsTodayInUtcOldestFirst() {
		var range = StatusAssembler.dayRange(Instant.parse("2026-03-10T23:59:59Z"), 3);

		assertThat(range).containsExactly(LocalDate.of(2026, 3, 8), LocalDate.of(2026, 3, 9), LocalDate.of(2026, 3, 10));
		assertThat(StatusAssembler.historyStart(NOW, 30)).isEqualTo(Instant.parse("2026-02-09T00:00:00Z"));
	}

	@Test
	void assemblesComponentsAndIncidents() {
		var api = target("API", 0, NOW);
		var db = target("Database", 4, NOW);
		var today = LocalDate.of(2026, 3, 10);
		var incident = new IncidentSummary(UUID.randomUUID(), db.monitorId(), "Database", NOW.minusSeconds(600), null,
				FailureReason.TIMEOUT);
		var inputs = new Inputs(NOW, List.of(api, db),
				Map.of(api.monitorId(), new Availability(1440, 1440), db.monitorId(), new Availability(1440, 1400)),
				Map.of(api.monitorId(), new Availability(43200, 43199)),
				Map.of(api.monitorId(), new TreeMap<>(Map.of(today, new Availability(720, 720)))),
				Map.of(api.monitorId(), 87), List.of(incident));

		var snapshot = StatusAssembler.assemble(inputs, CONFIG);

		assertThat(snapshot.overall()).isEqualTo(OverallStatus.PARTIAL_OUTAGE);
		var first = snapshot.components().getFirst();
		assertThat(first.name()).isEqualTo("API");
		assertThat(first.status()).isEqualTo(ComponentStatus.OPERATIONAL);
		assertThat(first.uptime24h()).isEqualTo(1.0);
		assertThat(first.p95LatencyMs24h()).isEqualTo(87);
		assertThat(first.days()).hasSize(30);
		assertThat(first.days().getLast()).extracting(Day::date, Day::level).containsExactly(today, Day.Level.GOOD);
		assertThat(first.days().getFirst().level()).isEqualTo(Day.Level.NO_DATA);
		assertThat(snapshot.components().get(1).status()).isEqualTo(ComponentStatus.OUTAGE);
		assertThat(snapshot.components().get(1).uptimeHistory()).as("no history yet").isNull();
		assertThat(snapshot.incidents()).singleElement().satisfies(entry -> {
			assertThat(entry.open()).isTrue();
			assertThat(entry.reason()).isEqualTo("Timeout");
			assertThat(entry.durationText()).isEqualTo("10m");
		});
	}

	@Test
	void percentagesAreTruncatedNeverRoundedUpToPerfect() {
		assertThat(StatusSnapshot.percent(0.999995)).isEqualTo("99.99%");
		assertThat(StatusSnapshot.percent(1.0)).isEqualTo("100.00%");
		assertThat(StatusSnapshot.percent(0.5)).isEqualTo("50.00%");
		assertThat(StatusSnapshot.percent(null)).isEqualTo("–");
	}

	private static OverallStatus overallOf(ComponentStatus... statuses) {
		var components = java.util.Arrays.stream(statuses)
			.map(s -> new StatusSnapshot.Component(UUID.randomUUID(), "c", s, null, null, null, null, List.of()))
			.toList();
		return StatusAssembler.overall(components);
	}

	private static TargetHealth target(String name, int consecutiveFailures, Instant lastCheckedAt) {
		return new TargetHealth(UUID.randomUUID(), name, lastCheckedAt, consecutiveFailures,
				consecutiveFailures > 0 ? NOW.minusSeconds(600) : null);
	}

}
