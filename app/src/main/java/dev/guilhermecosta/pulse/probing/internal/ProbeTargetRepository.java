package dev.guilhermecosta.pulse.probing.internal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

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
				INSERT INTO probe_target (monitor_id, url, method, expected_status, interval_seconds,
				                          timeout_ms, enabled, deleted, version, next_probe_at)
				VALUES (:id, :url, :method, :expectedStatus, :intervalSeconds, :timeoutMs, :enabled, FALSE,
				        :version, :now)
				ON CONFLICT (monitor_id) DO UPDATE SET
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
				    SELECT monitor_id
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
				RETURNING t.monitor_id, t.url, t.method, t.expected_status, t.timeout_ms
				""")
			.param("now", utc(now))
			.param("limit", limit)
			.query((rs, i) -> new ProbeTarget(rs.getObject("monitor_id", java.util.UUID.class), rs.getString("url"),
					ProbeMethod.valueOf(rs.getString("method")), rs.getInt("expected_status"),
					rs.getInt("timeout_ms")))
			.list();
	}

	static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
