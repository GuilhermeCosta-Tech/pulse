package dev.guilhermecosta.pulse.probing.internal;

import static dev.guilhermecosta.pulse.probing.internal.ProbeTargetRepository.utc;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import dev.guilhermecosta.pulse.probing.internal.ProbeResult.FailureReason;
import dev.guilhermecosta.pulse.probing.internal.ProbeResult.Outcome;

@Repository
class CheckResultRepository {

	private final JdbcClient jdbc;

	CheckResultRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	void save(UUID monitorId, ProbeResult result) {
		jdbc.sql("""
				INSERT INTO check_result (monitor_id, checked_at, outcome, failure_reason, status_code,
				                          latency_ms, error_detail)
				VALUES (:monitorId, :checkedAt, :outcome, :failureReason, :statusCode, :latencyMs, :errorDetail)
				""")
			.param("monitorId", monitorId)
			.param("checkedAt", utc(result.checkedAt()))
			.param("outcome", result.outcome().name())
			.param("failureReason", result.failureReason() != null ? result.failureReason().name() : null)
			.param("statusCode", result.statusCode())
			.param("latencyMs", result.latencyMs())
			.param("errorDetail", result.errorDetail())
			.update();
	}

	/** Most recent results first. */
	List<ProbeResult> findRecent(UUID monitorId, int limit) {
		return jdbc.sql("""
				SELECT checked_at, outcome, failure_reason, status_code, latency_ms, error_detail
				FROM check_result
				WHERE monitor_id = :monitorId
				ORDER BY checked_at DESC
				LIMIT :limit
				""")
			.param("monitorId", monitorId)
			.param("limit", limit)
			.query((rs, i) -> {
				var reason = rs.getString("failure_reason");
				return new ProbeResult(rs.getObject("checked_at", OffsetDateTime.class).toInstant(),
						Outcome.valueOf(rs.getString("outcome")), reason != null ? FailureReason.valueOf(reason) : null,
						rs.getObject("status_code", Integer.class), rs.getInt("latency_ms"),
						rs.getString("error_detail"));
			})
			.list();
	}

}
