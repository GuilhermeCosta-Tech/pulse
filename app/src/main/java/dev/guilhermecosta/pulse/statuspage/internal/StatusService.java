package dev.guilhermecosta.pulse.statuspage.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.locks.ReentrantLock;

import org.springframework.stereotype.Service;

import dev.guilhermecosta.pulse.incidents.IncidentHistory;
import dev.guilhermecosta.pulse.probing.ProbingStatistics;
import dev.guilhermecosta.pulse.statuspage.internal.StatusAssembler.Inputs;

/**
 * Builds the status snapshot and caches it for {@code pulse.statuspage.cache-ttl}.
 *
 * <p>The page is public, so traffic is not under our control. With the cache, the database sees at
 * most one set of aggregate queries per TTL per replica, however many visitors arrive. A lock makes
 * concurrent visitors after expiry wait for a single refresh instead of all querying at once.
 */
@Service
class StatusService {

	/** Incidents resolved more than this long ago drop off the page. */
	static final Duration INCIDENT_HISTORY = Duration.ofDays(7);
	static final int MAX_INCIDENTS = 20;

	private final ProbingStatistics probing;
	private final IncidentHistory incidents;
	private final StatusPageProperties config;
	private final Clock clock;
	private final ReentrantLock refreshLock = new ReentrantLock();
	private volatile Cached cached;

	StatusService(ProbingStatistics probing, IncidentHistory incidents, StatusPageProperties config, Clock clock) {
		this.probing = probing;
		this.incidents = incidents;
		this.config = config;
		this.clock = clock;
	}

	StatusSnapshot snapshot() {
		var current = cached;
		if (current != null && current.isFresh(clock.instant())) {
			return current.snapshot();
		}
		refreshLock.lock();
		try {
			current = cached;
			if (current != null && current.isFresh(clock.instant())) {
				return current.snapshot(); // another visitor refreshed while we waited
			}
			var snapshot = compute(clock.instant());
			cached = new Cached(snapshot, snapshot.generatedAt().plus(config.cacheTtl()));
			return snapshot;
		}
		finally {
			refreshLock.unlock();
		}
	}

	private StatusSnapshot compute(Instant now) {
		var historyStart = StatusAssembler.historyStart(now, config.historyDays());
		var last24hStart = StatusAssembler.last24hStart(now);
		var inputs = new Inputs(now, probing.activeTargets(), probing.availabilitySince(last24hStart),
				probing.availabilitySince(historyStart), probing.dailyAvailabilitySince(historyStart),
				probing.p95LatencyMsSince(last24hStart),
				incidents.openOrActiveSince(now.minus(INCIDENT_HISTORY), MAX_INCIDENTS));
		return StatusAssembler.assemble(inputs, config);
	}

	private record Cached(StatusSnapshot snapshot, Instant expiresAt) {

		boolean isFresh(Instant now) {
			return now.isBefore(expiresAt);
		}

	}

}
