package dev.guilhermecosta.pulse.probing.internal;

import static dev.guilhermecosta.pulse.probing.internal.ProbeTargetRepository.utc;

import java.time.Instant;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Batched deletes of expired probe data. Each call autocommits. */
@Repository
class RetentionRepository {

	private final JdbcClient jdbc;

	RetentionRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	int deleteResultsBefore(Instant cutoff, int limit) {
		return jdbc.sql("""
				DELETE FROM check_result
				WHERE id IN (
				    SELECT id FROM check_result
				    WHERE checked_at < :cutoff
				    LIMIT :limit
				    FOR UPDATE SKIP LOCKED
				)
				""").param("cutoff", utc(cutoff)).param("limit", limit).update();
	}

	int deleteRollupsBefore(Instant cutoff, int limit) {
		return jdbc.sql("""
				DELETE FROM check_rollup_hourly
				WHERE (monitor_id, hour) IN (
				    SELECT monitor_id, hour FROM check_rollup_hourly
				    WHERE hour < :cutoff
				    LIMIT :limit
				    FOR UPDATE SKIP LOCKED
				)
				""").param("cutoff", utc(cutoff)).param("limit", limit).update();
	}

}
