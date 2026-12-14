package dev.guilhermecosta.pulse.probing.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.guilhermecosta.pulse.TestcontainersConfiguration;
import dev.guilhermecosta.pulse.monitors.MonitorDeleted;
import dev.guilhermecosta.pulse.monitors.MonitorUpserted;
import dev.guilhermecosta.pulse.monitors.ProbeMethod;
import dev.guilhermecosta.pulse.probing.Availability;
import dev.guilhermecosta.pulse.probing.FailureReason;
import dev.guilhermecosta.pulse.probing.ProbingStatistics;

@SpringBootTest(properties = { "pulse.probing.enabled=false", "pulse.events.resubmission.enabled=false" })
@Import(TestcontainersConfiguration.class)
class ProbingStatisticsIT {

	private static final Instant DAY1 = Instant.parse("2026-03-01T10:15:00Z");

	@Autowired
	ProbingStatistics statistics;

	@Autowired
	ProbeRecorder recorder;

	@Autowired
	ProbeTargetRepository targets;

	@Autowired
	JdbcClient jdbc;

	UUID api;

	@BeforeEach
	void setUp() {
		jdbc.sql("TRUNCATE probe_target, check_result, check_rollup_hourly").update();
		api = UUID.randomUUID();
		targets.upsert(target(api, "API", true), DAY1);
	}

	@Test
	void rollupsAggregateResultsPerHourAndDay() {
		// Day 1: 3 probes in one hour (1 failed), 1 probe the next hour. Day 2: 2 healthy probes.
		recorder.record(api, up(DAY1));
		recorder.record(api, down(DAY1.plusSeconds(60)));
		recorder.record(api, up(DAY1.plusSeconds(120)));
		recorder.record(api, up(DAY1.plus(Duration.ofHours(1))));
		recorder.record(api, up(DAY1.plus(Duration.ofDays(1))));
		recorder.record(api, up(DAY1.plus(Duration.ofDays(1)).plusSeconds(60)));

		assertThat(statistics.availabilitySince(DAY1.minusSeconds(3600))).containsEntry(api, new Availability(6, 5));
		assertThat(statistics.availabilitySince(DAY1.plus(Duration.ofDays(1))))
			.as("window start is rounded down to the hour")
			.containsEntry(api, new Availability(2, 2));
		assertThat(statistics.dailyAvailabilitySince(DAY1).get(api))
			.containsEntry(LocalDate.of(2026, 3, 1), new Availability(4, 3))
			.containsEntry(LocalDate.of(2026, 3, 2), new Availability(2, 2));
		assertThat(hourlyRows()).isEqualTo(3);
	}

	@Test
	void p95IgnoresFailedProbes() {
		for (int i = 1; i <= 100; i++) {
			recorder.record(api, ProbeResult.up(DAY1.plusSeconds(i), 200, i * 10)); // 10..1000 ms
		}
		recorder.record(api, ProbeResult.down(DAY1.plusSeconds(500), FailureReason.TIMEOUT, null, 30_000, "slow"));

		var p95 = statistics.p95LatencyMsSince(DAY1).get(api);

		assertThat(p95).isBetween(945, 955); // percentile_cont of 10..1000 at 0.95 = 950.5
	}

	@Test
	void activeTargetsExcludeDisabledAndDeletedMonitors() {
		var disabled = UUID.randomUUID();
		var deleted = UUID.randomUUID();
		targets.upsert(target(disabled, "Disabled", false), DAY1);
		targets.upsert(target(deleted, "Deleted", true), DAY1);
		targets.markDeleted(new MonitorDeleted(deleted, 1), DAY1);
		recorder.record(api, down(DAY1));

		assertThat(statistics.activeTargets()).singleElement().satisfies(t -> {
			assertThat(t.name()).isEqualTo("API");
			assertThat(t.consecutiveFailures()).isEqualTo(1);
			assertThat(t.lastCheckedAt()).isEqualTo(DAY1);
		});
	}

	private int hourlyRows() {
		return jdbc.sql("SELECT count(*) FROM check_rollup_hourly WHERE monitor_id = ?").param(api)
			.query(Integer.class).single();
	}

	private static MonitorUpserted target(UUID id, String name, boolean enabled) {
		return new MonitorUpserted(id, name, "https://example.com/" + name, ProbeMethod.GET, 200, 60, 1_000, enabled,
				0);
	}

	private static ProbeResult up(Instant at) {
		return ProbeResult.up(at, 200, 50);
	}

	private static ProbeResult down(Instant at) {
		return ProbeResult.down(at, FailureReason.UNEXPECTED_STATUS, 500, 50, "expected 200 but got 500");
	}

}
