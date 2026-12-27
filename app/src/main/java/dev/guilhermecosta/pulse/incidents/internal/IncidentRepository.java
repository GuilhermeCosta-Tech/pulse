package dev.guilhermecosta.pulse.incidents.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import dev.guilhermecosta.pulse.incidents.internal.Incident.Resolution;
import dev.guilhermecosta.pulse.probing.FailureReason;

@Repository
class IncidentRepository {

	private static final String COLUMNS = """
			id, monitor_id, monitor_name, url, started_at, opened_at, resolved_at, resolution,
			failure_reason, failure_detail""";

	private final JdbcClient jdbc;

	IncidentRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Records that an observation made at {@code observedAt} is being applied for a monitor.
	 *
	 * <p>Returns {@code false} if an equal or newer observation was already applied, meaning this
	 * event is stale (redelivered or processed out of order) and must be ignored. The upsert also
	 * locks the monitor's row until the transaction ends, so handlers for the same monitor run one
	 * at a time while different monitors proceed in parallel.
	 */
	boolean acceptObservation(UUID monitorId, Instant observedAt) {
		return jdbc.sql("""
				INSERT INTO incident_monitor_state (monitor_id, last_observed_at)
				VALUES (:id, :observedAt)
				ON CONFLICT (monitor_id) DO UPDATE SET last_observed_at = EXCLUDED.last_observed_at
				WHERE incident_monitor_state.last_observed_at < EXCLUDED.last_observed_at
				""")
			.param("id", monitorId)
			.param("observedAt", utc(observedAt))
			.update() > 0;
	}

	/**
	 * Makes every future observation for a deleted monitor stale ({@code last_observed_at = infinity}),
	 * so a {@code ProbeFailed} published just before the deletion but processed after it cannot open
	 * an incident that would never resolve. Takes the same per-monitor lock as
	 * {@link #acceptObservation}.
	 */
	void rejectFutureObservations(UUID monitorId) {
		jdbc.sql("""
				INSERT INTO incident_monitor_state (monitor_id, last_observed_at)
				VALUES (:id, 'infinity')
				ON CONFLICT (monitor_id) DO UPDATE SET last_observed_at = 'infinity'
				""")
			.param("id", monitorId)
			.update();
	}

	Optional<Incident> findOpen(UUID monitorId) {
		return jdbc.sql("SELECT " + COLUMNS + " FROM incident WHERE monitor_id = :id AND resolved_at IS NULL")
			.param("id", monitorId)
			.query(IncidentRepository::map)
			.optional();
	}

	int countOpen() {
		return jdbc.sql("SELECT count(*) FROM incident WHERE resolved_at IS NULL").query(Integer.class).single();
	}

	void insert(Incident incident) {
		jdbc.sql("""
				INSERT INTO incident (id, monitor_id, monitor_name, url, started_at, opened_at, failure_reason,
				                      failure_detail)
				VALUES (:id, :monitorId, :monitorName, :url, :startedAt, :openedAt, :failureReason, :failureDetail)
				""")
			.param("id", incident.id())
			.param("monitorId", incident.monitorId())
			.param("monitorName", incident.monitorName())
			.param("url", incident.url())
			.param("startedAt", utc(incident.startedAt()))
			.param("openedAt", utc(incident.openedAt()))
			.param("failureReason", incident.failureReason().name())
			.param("failureDetail", incident.failureDetail())
			.update();
	}

	void resolve(UUID incidentId, Instant resolvedAt, Resolution resolution) {
		jdbc.sql("""
				UPDATE incident SET resolved_at = :resolvedAt, resolution = :resolution
				WHERE id = :id AND resolved_at IS NULL
				""")
			.param("id", incidentId)
			.param("resolvedAt", utc(resolvedAt))
			.param("resolution", resolution.name())
			.update();
	}

	/** Most recently opened first. */
	List<Incident> findRecent(boolean openOnly, UUID monitorId, int limit) {
		return jdbc.sql("SELECT " + COLUMNS + """
				 FROM incident
				WHERE (:openOnly = FALSE OR resolved_at IS NULL)
				  AND (CAST(:monitorId AS UUID) IS NULL OR monitor_id = :monitorId)
				ORDER BY opened_at DESC
				LIMIT :limit
				""")
			.param("openOnly", openOnly)
			.param("monitorId", monitorId)
			.param("limit", limit)
			.query(IncidentRepository::map)
			.list();
	}

	/** Open incidents plus those opened or resolved since {@code since}, most recently opened first. */
	List<Incident> findOpenOrActiveSince(Instant since, int limit) {
		return jdbc.sql("SELECT " + COLUMNS + """
				 FROM incident
				WHERE resolved_at IS NULL OR opened_at >= :since OR resolved_at >= :since
				ORDER BY opened_at DESC
				LIMIT :limit
				""")
			.param("since", utc(since))
			.param("limit", limit)
			.query(IncidentRepository::map)
			.list();
	}

	private static Incident map(ResultSet rs, int row) throws SQLException {
		var resolution = rs.getString("resolution");
		return new Incident(rs.getObject("id", UUID.class), rs.getObject("monitor_id", UUID.class),
				rs.getString("monitor_name"), rs.getString("url"), instant(rs, "started_at"), instant(rs, "opened_at"),
				instant(rs, "resolved_at"), resolution != null ? Resolution.valueOf(resolution) : null,
				FailureReason.valueOf(rs.getString("failure_reason")), rs.getString("failure_detail"));
	}

	private static Instant instant(ResultSet rs, String column) throws SQLException {
		var value = rs.getObject(column, OffsetDateTime.class);
		return value != null ? value.toInstant() : null;
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
