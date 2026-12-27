package dev.guilhermecosta.pulse.probing.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.guilhermecosta.pulse.TestDatabase;
import dev.guilhermecosta.pulse.TestcontainersConfiguration;

@SpringBootTest(properties = { "pulse.probing.enabled=false", "pulse.events.resubmission.enabled=false",
		"pulse.probing.retention.raw-results=7d", "pulse.probing.retention.rollups=100d",
		"pulse.probing.retention.batch-size=10" })
@Import(TestcontainersConfiguration.class)
class RetentionJobIT {

	@Autowired
	RetentionJob job;

	@Autowired
	CheckResultRepository results;

	@Autowired
	StatisticsRepository statistics;

	@Autowired
	Clock clock;

	@Autowired
	JdbcClient jdbc;

	final UUID monitor = UUID.randomUUID();

	@BeforeEach
	void setUp() {
		TestDatabase.clear(jdbc);
	}

	@Test
	void deletesOnlyExpiredDataAcrossSeveralBatches() {
		for (int i = 0; i < 25; i++) { // 2.5 batches
			record(Duration.ofDays(8).plusSeconds(i));
		}
		record(Duration.ofDays(6));
		record(Duration.ofDays(101));

		job.deleteExpired();

		assertThat(count("check_result")).isEqualTo(1);
		// Raw results from 8 days ago are gone, but the availability derived from them is not.
		assertThat(statistics.availabilitySince(clock.instant().minus(Duration.ofDays(30)))).singleElement()
			.satisfies(row -> assertThat(row.availability().checks()).isEqualTo(26));
		assertThat(statistics.availabilitySince(clock.instant().minus(Duration.ofDays(200)))).singleElement()
			.satisfies(row -> assertThat(row.availability().checks()).as("101 days old is dropped").isEqualTo(26));
	}

	@Test
	void replicasCanRunItAtTheSameTime() throws Exception {
		for (int i = 0; i < 200; i++) {
			record(Duration.ofDays(8).plusSeconds(i));
		}
		Callable<Void> replica = () -> {
			job.deleteExpired();
			return null;
		};

		try (var executor = Executors.newFixedThreadPool(4)) {
			for (var run : executor.invokeAll(List.of(replica, replica, replica, replica))) {
				run.get(); // no deadlock, no error
			}
		}
		job.deleteExpired(); // whatever was locked by another replica is picked up by the next run

		assertThat(count("check_result")).isZero();
	}

	private void record(Duration age) {
		var result = ProbeResult.up(clock.instant().minus(age), 200, 50);
		results.save(monitor, result);
		statistics.addToRollup(monitor, result);
	}

	private int count(String table) {
		return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
	}

}
