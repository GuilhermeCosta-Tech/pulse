package dev.guilhermecosta.pulse.probing.internal;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PreDestroy;

/**
 * Claims due targets and probes them concurrently on virtual threads.
 *
 * <p>The tick never waits for probes to finish, so one slow endpoint cannot delay the others.
 * Concurrency is bounded by a semaphore: the scheduler only claims as many targets as it has free
 * permits, which keeps unclaimed work in the database where another instance can pick it up.
 */
@Component
@ConditionalOnBooleanProperty(name = "pulse.probing.enabled", matchIfMissing = true)
class ProbeScheduler {

	private static final Logger log = LoggerFactory.getLogger(ProbeScheduler.class);

	/** Pulse's own SLO: 99.9 % of probes start within this time of their schedule (docs/slo.md). */
	static final Duration SCHEDULE_LAG_OBJECTIVE = Duration.ofSeconds(5);

	private final ProbeTargetRepository targets;
	private final ProbeRecorder recorder;
	private final HttpProber prober;
	private final Clock clock;
	private final MeterRegistry meters;
	private final Timer scheduleLag;
	private final int batchSize;
	private final Semaphore permits;
	private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

	ProbeScheduler(ProbeTargetRepository targets, ProbeRecorder recorder, HttpProber prober, Clock clock,
			MeterRegistry meters, ProbingProperties properties) {
		this.targets = targets;
		this.recorder = recorder;
		this.prober = prober;
		this.clock = clock;
		this.meters = meters;
		this.batchSize = properties.batchSize();
		this.permits = new Semaphore(properties.maxInFlight());
		this.scheduleLag = Timer.builder("pulse.probe.schedule.lag")
			.description("How late probes start compared with their schedule")
			.serviceLevelObjectives(Duration.ofSeconds(1), Duration.ofSeconds(2), SCHEDULE_LAG_OBJECTIVE,
					Duration.ofSeconds(30))
			.register(meters);
		Gauge.builder("pulse.probe.in.flight", permits, p -> properties.maxInFlight() - p.availablePermits())
			.description("Probes running on this instance")
			.register(meters);
	}

	@Scheduled(fixedDelayString = "${pulse.probing.tick}")
	void tick() {
		int capacity = Math.min(batchSize, permits.availablePermits());
		if (capacity == 0) {
			log.warn("All probe slots busy; skipping tick");
			return;
		}
		for (var target : targets.claimDue(clock.instant(), capacity)) {
			permits.acquireUninterruptibly(); // never blocks: claimed <= available permits
			executor.submit(() -> {
				try {
					execute(target);
				}
				finally {
					permits.release();
				}
			});
		}
	}

	private void execute(ProbeTarget target) {
		scheduleLag.record(Duration.between(target.dueAt(), clock.instant()));
		try {
			var result = prober.probe(target);
			recorder.record(target.monitorId(), result);
			Timer.builder("pulse.probe.latency")
				.description("Time until response headers arrived or the probe failed")
				.tag("outcome", result.outcome().name())
				.tag("reason", result.failureReason() != null ? result.failureReason().name() : "NONE")
				.register(meters)
				.record(result.latencyMs(), TimeUnit.MILLISECONDS);
		}
		catch (RuntimeException ex) {
			log.error("Probe for monitor {} failed unexpectedly", target.monitorId(), ex);
		}
	}

	/**
	 * Lets in-flight probes finish (each is bounded by its timeout, max 30 s, usually far less) but
	 * stays within the orchestrator's grace period; unfinished probes are simply retried next interval.
	 */
	@PreDestroy
	void shutdown() throws InterruptedException {
		executor.shutdown();
		if (!executor.awaitTermination(15, TimeUnit.SECONDS)) {
			executor.shutdownNow();
		}
	}

}
