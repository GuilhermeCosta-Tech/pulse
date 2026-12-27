package dev.guilhermecosta.pulse.probing.internal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import dev.guilhermecosta.pulse.monitors.MonitorDeleted;
import dev.guilhermecosta.pulse.monitors.MonitorUpserted;
import dev.guilhermecosta.pulse.monitors.ProbeMethod;

@Repository
class ProbeTargetRepository {

	private final JdbcClient jdbc;

	ProbeTargetRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Inserts or updates the target from a monitor snapshot. The {@code WHERE} clause makes this
	 * idempotent and order-safe: redelivered or out-of-order events with an older version are no-ops.
	 * A changed monitor is due immediately, so edits are verified right away.
	 *
	 * @return {@code true} if the read model changed
	 */
	boolean upsert(MonitorUpserted event, Instant now) {
		return jdbc.sql("""
				INSERT INTO probe_target (monitor_id, name, url, method, expected_status, interval_seconds,
				                          timeout_ms, enabled, deleted, version, next_probe_at)
				VALUES (:id, :name, :url, :method, :expectedStatus, :intervalSeconds, :timeoutMs, :enabled, FALSE,
				        :version, :now)
				ON CONFLICT (monitor_id) DO UPDATE SET
				    name = EXCLUDED.name,
				    url = EXCLUDED.url,
				    method = EXCLUDED.method,
				    expected_status = EXCLUDED.expected_status,
				    interval_seconds = EXCLUDED.interval_seconds,
				    timeout_ms = EXCLUDED.timeout_ms,
				    enabled = EXCLUDED.enabled,
				    version = EXCLUDED.version,
				    next_probe_at = EXCLUDED.next_probe_at
				WHERE probe_target.version < EXCLUDED.version
				""")
			.param("id", event.monitorId())
			.param("name", event.name())
			.param("url", event.url())
			.param("method", event.method().name())
			.param("expectedStatus", event.expectedStatus())
			.param("intervalSeconds", event.intervalSeconds())
			.param("timeoutMs", event.timeoutMs())
			.param("enabled", event.enabled())
			.param("version", event.version())
			.param("now", utc(now))
			.update() > 0;
	}

	/**
	 * Marks the target as deleted, keeping a tombstone so a late {@link MonitorUpserted} with an older
	 * version cannot bring it back.
	 */
	boolean markDeleted(MonitorDeleted event, Instant now) {
		return jdbc.sql("""
				INSERT INTO probe_target (monitor_id, url, method, expected_status, interval_seconds,
				                          timeout_ms, enabled, deleted, version, next_probe_at)
				VALUES (:id, '', 'GET', 200, 60, 1000, FALSE, TRUE, :version, :now)
				ON CONFLICT (monitor_id) DO UPDATE SET
				    enabled = FALSE,
				    deleted = TRUE,
				    version = EXCLUDED.version
				WHERE probe_target.version < EXCLUDED.version
				""")
			.param("id", event.monitorId())
			.param("version", event.version())
			.param("now", utc(now))
			.update() > 0;
	}

	/**
	 * Atomically claims up to {@code limit} due targets and reschedules them.
	 *
	 * <p>{@code FOR UPDATE SKIP LOCKED} lets several instances claim concurrently: rows locked by one
	 * claimer are skipped by the others, so each due target is handed to exactly one instance per
	 * interval, with no leader election or distributed lock. Rescheduling happens in the same
	 * statement, so a crash after the claim simply means that probe is skipped until the next interval.
	 */
	List<ProbeTarget> claimDue(Instant now, int limit) {
		return jdbc.sql("""
				WITH due AS (
				    SELECT monitor_id, next_probe_at AS due_at
				    FROM probe_target
				    WHERE enabled AND NOT deleted AND next_probe_at <= :now
				    ORDER BY next_probe_at
				    LIMIT :limit
				    FOR UPDATE SKIP LOCKED
				)
				UPDATE probe_target t
				SET next_probe_at = CAST(:now AS TIMESTAMPTZ) + make_interval(secs => t.interval_seconds)
				FROM due
				WHERE t.monitor_id = due.monitor_id
				RETURNING t.monitor_id, t.url, t.method, t.expected_status, t.timeout_ms, due.due_at
				""")
			.param("now", utc(now))
			.param("limit", limit)
			.query((rs, i) -> new ProbeTarget(rs.getObject("monitor_id", UUID.class), rs.getString("url"),
					ProbeMethod.valueOf(rs.getString("method")), rs.getInt("expected_status"),
					rs.getInt("timeout_ms"), instant(rs.getObject("due_at", OffsetDateTime.class))))
			.list();
	}

	/**
	 * Reads a target's health state and locks its row until the transaction ends, so concurrent
	 * results for the same target are applied one at a time.
	 */
	Optional<HealthState> lockHealthState(UUID monitorId) {
		return jdbc.sql("""
				SELECT name, url, deleted, consecutive_failures, failing_since, last_checked_at
				FROM probe_target
				WHERE monitor_id = :id
				FOR UPDATE
				""")
			.param("id", monitorId)
			.query((rs, i) -> new HealthState(rs.getString("name"), rs.getString("url"), rs.getBoolean("deleted"),
					rs.getInt("consecutive_failures"), instant(rs.getObject("failing_since", OffsetDateTime.class)),
					instant(rs.getObject("last_checked_at", OffsetDateTime.class))))
			.optional();
	}

	void updateHealthState(UUID monitorId, int consecutiveFailures, Instant failingSince, Instant lastCheckedAt) {
		jdbc.sql("""
				UPDATE probe_target
				SET consecutive_failures = :failures, failing_since = :failingSince, last_checked_at = :lastCheckedAt
				WHERE monitor_id = :id
				""")
			.param("id", monitorId)
			.param("failures", consecutiveFailures)
			.param("failingSince", failingSince != null ? utc(failingSince) : null)
			.param("lastCheckedAt", utc(lastCheckedAt))
			.update();
	}

	record HealthState(String name, String url, boolean deleted, int consecutiveFailures, Instant failingSince,
			Instant lastCheckedAt) {
	}

	private static Instant instant(OffsetDateTime value) {
		return value != null ? value.toInstant() : null;
	}

	static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
