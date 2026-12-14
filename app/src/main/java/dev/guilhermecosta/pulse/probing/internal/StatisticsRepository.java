package dev.guilhermecosta.pulse.probing.internal;

import static dev.guilhermecosta.pulse.probing.internal.ProbeTargetRepository.utc;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import dev.guilhermecosta.pulse.probing.Availability;
import dev.guilhermecosta.pulse.probing.TargetHealth;
import dev.guilhermecosta.pulse.probing.internal.ProbeResult.Outcome;

/** Hourly rollups (written per probe) and read-side aggregate queries. */
@Repository
class StatisticsRepository {

	private final JdbcClient jdbc;

	StatisticsRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Adds one probe result to its UTC hour bucket. Called in the same transaction as the result insert. */
	void addToRollup(UUID monitorId, ProbeResult result) {
		jdbc.sql("""
				INSERT INTO check_rollup_hourly (monitor_id, hour, checks, up_checks, latency_sum_ms)
				VALUES (:monitorId, :hour, 1, :up, :latency)
				ON CONFLICT (monitor_id, hour) DO UPDATE SET
				    checks = check_rollup_hourly.checks + 1,
				    up_checks = check_rollup_hourly.up_checks + EXCLUDED.up_checks,
				    latency_sum_ms = check_rollup_hourly.latency_sum_ms + EXCLUDED.latency_sum_ms
				""")
			.param("monitorId", monitorId)
			.param("hour", utc(result.checkedAt().truncatedTo(ChronoUnit.HOURS)))
			.param("up", result.outcome() == Outcome.UP ? 1 : 0)
			.param("latency", result.latencyMs())
			.update();
	}

	List<TargetHealth> activeTargets() {
		return jdbc.sql("""
				SELECT monitor_id, name, consecutive_failures, failing_since, last_checked_at
				FROM probe_target
				WHERE enabled AND NOT deleted
				ORDER BY name
				""")
			.query((rs, i) -> new TargetHealth(rs.getObject("monitor_id", UUID.class), rs.getString("name"),
					instant(rs.getObject("last_checked_at", OffsetDateTime.class)), rs.getInt("consecutive_failures"),
					instant(rs.getObject("failing_since", OffsetDateTime.class))))
			.list();
	}

	/** Availability per monitor from hourly rollups; {@code since} is rounded down to its hour. */
	List<MonitorAvailability> availabilitySince(Instant since) {
		return jdbc.sql("""
				SELECT monitor_id, sum(checks) AS checks, sum(up_checks) AS up_checks
				FROM check_rollup_hourly
				WHERE hour >= :since
				GROUP BY monitor_id
				""")
			.param("since", utc(since.truncatedTo(ChronoUnit.HOURS)))
			.query((rs, i) -> new MonitorAvailability(rs.getObject("monitor_id", UUID.class),
					new Availability(rs.getLong("checks"), rs.getLong("up_checks"))))
			.list();
	}

	/** Availability per monitor and UTC day, from hourly rollups. */
	List<DailyRow> dailyAvailabilitySince(Instant since) {
		return jdbc.sql("""
				SELECT monitor_id, CAST(date_trunc('day', hour, 'UTC') AT TIME ZONE 'UTC' AS DATE) AS day,
				       sum(checks) AS checks, sum(up_checks) AS up_checks
				FROM check_rollup_hourly
				WHERE hour >= :since
				GROUP BY monitor_id, day
				""")
			.param("since", utc(since.truncatedTo(ChronoUnit.DAYS)))
			.query((rs, i) -> new DailyRow(rs.getObject("monitor_id", UUID.class),
					rs.getObject("day", LocalDate.class),
					new Availability(rs.getLong("checks"), rs.getLong("up_checks"))))
			.list();
	}

	/**
	 * 95th percentile latency of successful probes per monitor, from raw results: percentiles cannot
	 * be derived from rollups. Bounded to a short window (e.g. 24 h) to keep the scan small.
	 */
	List<MonitorLatency> p95LatencySince(Instant since) {
		return jdbc.sql("""
				SELECT monitor_id, percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms) AS p95
				FROM check_result
				WHERE checked_at >= :since AND outcome = 'UP'
				GROUP BY monitor_id
				""")
			.param("since", utc(since))
			.query((rs, i) -> new MonitorLatency(rs.getObject("monitor_id", UUID.class),
					(int) Math.round(rs.getDouble("p95"))))
			.list();
	}

	record MonitorAvailability(UUID monitorId, Availability availability) {
	}

	record DailyRow(UUID monitorId, LocalDate day, Availability availability) {
	}

	record MonitorLatency(UUID monitorId, int p95Ms) {
	}

	private static Instant instant(OffsetDateTime value) {
		return value != null ? value.toInstant() : null;
	}

}
