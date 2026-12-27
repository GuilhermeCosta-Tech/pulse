package dev.guilhermecosta.pulse.probing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import dev.guilhermecosta.pulse.TestDatabase;
import dev.guilhermecosta.pulse.TestcontainersConfiguration;
import dev.guilhermecosta.pulse.monitors.MonitorDeleted;
import dev.guilhermecosta.pulse.monitors.MonitorUpserted;
import dev.guilhermecosta.pulse.monitors.ProbeMethod;
import dev.guilhermecosta.pulse.probing.FailureReason;
import dev.guilhermecosta.pulse.probing.ProbeFailed;
import dev.guilhermecosta.pulse.probing.ProbeRecovered;

@SpringBootTest(properties = { "pulse.probing.enabled=false", "pulse.events.resubmission.enabled=false" })
@Import(TestcontainersConfiguration.class)
@RecordApplicationEvents
class ProbeRecorderIT {

	private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

	@Autowired
	ProbeRecorder recorder;

	@Autowired
	ProbeTargetRepository targets;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	ApplicationEvents events;

	UUID monitorId;

	@BeforeEach
	void setUp() {
		TestDatabase.clear(jdbc);
		monitorId = UUID.randomUUID();
		targets.upsert(new MonitorUpserted(monitorId, "API", "https://api.example.com", ProbeMethod.GET, 200, 60,
				1_000, true, 0), T0);
	}

	@Test
	void everyFailurePublishesTheRunLengthAndWhenItStarted() {
		recorder.record(monitorId, down(T0.plusSeconds(60)));
		recorder.record(monitorId, down(T0.plusSeconds(120)));
		recorder.record(monitorId, down(T0.plusSeconds(180)));

		assertThat(events.stream(ProbeFailed.class))
			.extracting(ProbeFailed::consecutiveFailures, ProbeFailed::failingSince)
			.containsExactly(tuple(1, T0.plusSeconds(60)),
					tuple(2, T0.plusSeconds(60)),
					tuple(3, T0.plusSeconds(60)));
		assertThat(events.stream(ProbeFailed.class).findFirst().orElseThrow())
			.extracting(ProbeFailed::monitorName, ProbeFailed::reason)
			.containsExactly("API", FailureReason.TIMEOUT);
	}

	@Test
	void recoveryIsPublishedOnceOnTheTransition() {
		recorder.record(monitorId, down(T0.plusSeconds(60)));
		recorder.record(monitorId, down(T0.plusSeconds(120)));
		recorder.record(monitorId, up(T0.plusSeconds(180)));
		recorder.record(monitorId, up(T0.plusSeconds(240)));

		assertThat(events.stream(ProbeRecovered.class)).singleElement()
			.extracting(ProbeRecovered::failedProbes, ProbeRecovered::failingSince, ProbeRecovered::checkedAt)
			.containsExactly(2, T0.plusSeconds(60), T0.plusSeconds(180));
	}

	@Test
	void healthyProbesPublishNothing() {
		recorder.record(monitorId, up(T0.plusSeconds(60)));
		recorder.record(monitorId, up(T0.plusSeconds(120)));

		assertThat(events.stream(ProbeFailed.class)).isEmpty();
		assertThat(events.stream(ProbeRecovered.class)).isEmpty();
		assertThat(resultCount()).isEqualTo(2);
	}

	@Test
	void aResultFinishingLateDoesNotOverwriteNewerState() {
		recorder.record(monitorId, up(T0.plusSeconds(120)));
		recorder.record(monitorId, down(T0.plusSeconds(60))); // older probe, completed later

		assertThat(events.stream(ProbeFailed.class)).isEmpty();
		assertThat(resultCount()).as("result is still stored").isEqualTo(2);
	}

	@Test
	void deletedMonitorsPublishNothing() {
		targets.markDeleted(new MonitorDeleted(monitorId, 1), T0);

		recorder.record(monitorId, down(T0.plusSeconds(60)));

		assertThat(events.stream(ProbeFailed.class)).isEmpty();
	}

	private int resultCount() {
		return jdbc.sql("SELECT count(*) FROM check_result WHERE monitor_id = ?").param(monitorId)
			.query(Integer.class).single();
	}

	private static ProbeResult down(Instant at) {
		return ProbeResult.down(at, FailureReason.TIMEOUT, null, 1_000, "no response within 1000 ms");
	}

	private static ProbeResult up(Instant at) {
		return ProbeResult.up(at, 200, 42);
	}

}
