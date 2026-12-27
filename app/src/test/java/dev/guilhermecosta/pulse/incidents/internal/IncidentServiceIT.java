package dev.guilhermecosta.pulse.incidents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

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
import dev.guilhermecosta.pulse.incidents.IncidentOpened;
import dev.guilhermecosta.pulse.incidents.IncidentResolved;
import dev.guilhermecosta.pulse.incidents.internal.Incident.Resolution;
import dev.guilhermecosta.pulse.monitors.MonitorDeleted;
import dev.guilhermecosta.pulse.probing.FailureReason;
import dev.guilhermecosta.pulse.probing.ProbeFailed;
import dev.guilhermecosta.pulse.probing.ProbeRecovered;

@SpringBootTest(properties = { "pulse.probing.enabled=false", "pulse.events.resubmission.enabled=false",
		"pulse.incidents.failure-threshold=3" })
@Import(TestcontainersConfiguration.class)
@RecordApplicationEvents
class IncidentServiceIT {

	private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

	@Autowired
	IncidentService service;

	@Autowired
	IncidentRepository incidents;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	ApplicationEvents events;

	UUID monitorId;

	@BeforeEach
	void setUp() {
		TestDatabase.clear(jdbc);
		monitorId = UUID.randomUUID();
	}

	@Test
	void opensOnceTheThresholdIsReached() {
		service.onProbeFailed(failed(1));
		service.onProbeFailed(failed(2));
		assertThat(incidents.findOpen(monitorId)).isEmpty();

		service.onProbeFailed(failed(3));

		var opened = events.stream(IncidentOpened.class).toList();
		assertThat(opened).singleElement().satisfies(e -> {
			assertThat(e.startedAt()).as("first failure, not threshold time").isEqualTo(at(1));
			assertThat(e.openedAt()).isEqualTo(at(3));
			assertThat(e.reason()).isEqualTo(FailureReason.UNEXPECTED_STATUS);
		});
		assertThat(incidents.findOpen(monitorId)).isPresent();
	}

	@Test
	void furtherFailuresDoNotOpenAnotherIncident() {
		for (int i = 1; i <= 6; i++) {
			service.onProbeFailed(failed(i));
		}

		assertThat(events.stream(IncidentOpened.class)).hasSize(1);
		assertThat(incidents.findRecent(false, monitorId, 10)).hasSize(1);
	}

	@Test
	void resolvesOnRecovery() {
		for (int i = 1; i <= 3; i++) {
			service.onProbeFailed(failed(i));
		}

		service.onProbeRecovered(new ProbeRecovered(monitorId, at(5), at(1), 4));

		assertThat(events.stream(IncidentResolved.class)).singleElement()
			.satisfies(e -> assertThat(e.downtime()).isEqualTo(Duration.ofMinutes(4)));
		assertThat(incidents.findOpen(monitorId)).isEmpty();
		assertThat(incidents.findRecent(false, monitorId, 1)).singleElement()
			.extracting(Incident::resolution)
			.isEqualTo(Resolution.RECOVERED);
	}

	@Test
	void staleOrRedeliveredEventsAreIgnored() {
		for (int i = 1; i <= 3; i++) {
			service.onProbeFailed(failed(i));
		}
		service.onProbeRecovered(new ProbeRecovered(monitorId, at(4), at(1), 3));

		service.onProbeFailed(failed(3)); // redelivered, older than the recovery
		service.onProbeRecovered(new ProbeRecovered(monitorId, at(4), at(1), 3)); // redelivered

		assertThat(incidents.findOpen(monitorId)).as("not reopened by a stale failure").isEmpty();
		assertThat(events.stream(IncidentOpened.class)).hasSize(1);
		assertThat(events.stream(IncidentResolved.class)).hasSize(1);
	}

	@Test
	void deletingTheMonitorClosesSilentlyAndBlocksLateFailures() {
		for (int i = 1; i <= 3; i++) {
			service.onProbeFailed(failed(i));
		}

		service.onMonitorDeleted(new MonitorDeleted(monitorId, 5));
		service.onProbeFailed(failed(4)); // published before the delete, processed after

		assertThat(incidents.findOpen(monitorId)).isEmpty();
		assertThat(incidents.findRecent(false, monitorId, 10)).singleElement()
			.extracting(Incident::resolution)
			.isEqualTo(Resolution.MONITOR_DELETED);
		assertThat(events.stream(IncidentResolved.class)).as("nobody is paged for a deleted monitor").isEmpty();
	}

	@Test
	void concurrentHandlersOpenExactlyOneIncident() throws Exception {
		int handlers = 8;
		var start = new CountDownLatch(1);
		var tasks = new ArrayList<Callable<Void>>();
		for (int i = 0; i < handlers; i++) {
			int failures = 3 + i; // every event alone would open an incident
			tasks.add(() -> {
				start.await();
				service.onProbeFailed(failed(failures));
				return null;
			});
		}

		try (var executor = Executors.newFixedThreadPool(handlers)) {
			var futures = tasks.stream().map(executor::submit).toList();
			start.countDown();
			for (var future : futures) {
				future.get();
			}
		}

		assertThat(incidents.findRecent(false, monitorId, 10)).hasSize(1);
	}

	/** A failed probe that is the n-th consecutive failure, n minutes after T0, run started at minute 1. */
	private ProbeFailed failed(int consecutiveFailures) {
		return new ProbeFailed(monitorId, "API", "https://api.example.com", at(consecutiveFailures), at(1),
				consecutiveFailures, FailureReason.UNEXPECTED_STATUS, 503, "expected 200 but got 503");
	}

	private static Instant at(int minute) {
		return T0.plus(Duration.ofMinutes(minute));
	}

}
