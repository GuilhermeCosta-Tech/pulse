package dev.guilhermecosta.pulse.notifications.internal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Delivery state per (incident, transition, channel). Every statement autocommits: claims must be
 * visible to other workers before the slow network call, and no connection is held during it.
 */
@Repository
class DeliveryRepository {

	enum Status {
		PENDING, SENDING, SENT, ABANDONED
	}

	record Key(UUID incidentId, Alert.Transition transition, String channel) {
	}

	private final JdbcClient jdbc;

	DeliveryRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	void createIfAbsent(Key key, Instant now) {
		jdbc.sql("""
				INSERT INTO notification_delivery (incident_id, transition, channel, status, next_attempt_at, created_at)
				VALUES (:incidentId, :transition, :channel, 'PENDING', :now, :now)
				ON CONFLICT (incident_id, transition, channel) DO NOTHING
				""")
			.params(params(key))
			.param("now", utc(now))
			.update();
	}

	/**
	 * Atomically takes the right to attempt delivery: the row must be pending with its backoff
	 * elapsed, or stuck in {@code SENDING} past its lease (the previous worker died mid-attempt).
	 *
	 * @return the attempt number if claimed, empty if another worker owns it or it is not due yet
	 */
	Optional<Integer> claim(Key key, Instant now, Instant leaseUntil) {
		return jdbc.sql("""
				UPDATE notification_delivery
				SET status = 'SENDING', lease_until = :leaseUntil, attempts = attempts + 1
				WHERE incident_id = :incidentId AND transition = :transition AND channel = :channel
				  AND ((status = 'PENDING' AND next_attempt_at <= :now)
				    OR (status = 'SENDING' AND lease_until < :now))
				RETURNING attempts
				""")
			.params(params(key))
			.param("now", utc(now))
			.param("leaseUntil", utc(leaseUntil))
			.query(Integer.class)
			.optional();
	}

	Optional<Status> status(Key key) {
		return jdbc.sql("""
				SELECT status FROM notification_delivery
				WHERE incident_id = :incidentId AND transition = :transition AND channel = :channel
				""")
			.params(params(key))
			.query((rs, i) -> Status.valueOf(rs.getString("status")))
			.optional();
	}

	void markSent(Key key, Instant now) {
		jdbc.sql("""
				UPDATE notification_delivery
				SET status = 'SENT', sent_at = :now, lease_until = NULL, last_error = NULL
				WHERE incident_id = :incidentId AND transition = :transition AND channel = :channel
				""")
			.params(params(key))
			.param("now", utc(now))
			.update();
	}

	void scheduleRetry(Key key, Instant nextAttemptAt, String error) {
		jdbc.sql("""
				UPDATE notification_delivery
				SET status = 'PENDING', next_attempt_at = :nextAttemptAt, lease_until = NULL, last_error = :error
				WHERE incident_id = :incidentId AND transition = :transition AND channel = :channel
				""")
			.params(params(key))
			.param("nextAttemptAt", utc(nextAttemptAt))
			.param("error", truncate(error))
			.update();
	}

	void abandon(Key key, String error) {
		jdbc.sql("""
				UPDATE notification_delivery
				SET status = 'ABANDONED', lease_until = NULL, last_error = :error
				WHERE incident_id = :incidentId AND transition = :transition AND channel = :channel
				""")
			.params(params(key))
			.param("error", truncate(error))
			.update();
	}

	private static Map<String, Object> params(Key key) {
		return Map.of("incidentId", key.incidentId(), "transition", key.transition().name(), "channel",
				key.channel());
	}

	private static String truncate(String text) {
		return text == null || text.length() <= 512 ? text : text.substring(0, 512);
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
