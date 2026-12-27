package dev.guilhermecosta.pulse;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;

/**
 * Outbox backlog. Completed publications are deleted, so whatever is in the table is unfinished
 * work: a growing age means a listener keeps failing or events are stuck.
 *
 * <p>Read from the database on each scrape. All replicas report the same value: aggregate with
 * {@code max}, not {@code sum}.
 */
@Component
class OutboxMetrics implements MeterBinder {

	private final JdbcClient jdbc;

	OutboxMetrics(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public void bindTo(MeterRegistry registry) {
		Gauge.builder("pulse.outbox.pending", this::pending)
			.description("Event publications not completed yet")
			.register(registry);
		Gauge.builder("pulse.outbox.oldest.age", this::oldestAgeSeconds)
			.description("Age of the oldest event publication not completed yet")
			.baseUnit("seconds")
			.register(registry);
	}

	private double pending() {
		return jdbc.sql("SELECT count(*) FROM event_publication WHERE completion_date IS NULL")
			.query(Double.class)
			.single();
	}

	private double oldestAgeSeconds() {
		return jdbc.sql("""
				SELECT coalesce(extract(epoch FROM now() - min(publication_date)), 0)
				FROM event_publication
				WHERE completion_date IS NULL
				""").query(Double.class).single();
	}

}
