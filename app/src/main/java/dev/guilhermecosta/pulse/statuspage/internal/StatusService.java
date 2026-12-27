package dev.guilhermecosta.pulse.statuspage.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

import dev.guilhermecosta.pulse.incidents.IncidentHistory;
import dev.guilhermecosta.pulse.probing.ProbingStatistics;
import dev.guilhermecosta.pulse.statuspage.internal.StatusAssembler.Inputs;

/**
 * Builds and renders the status snapshot, and caches the result for {@code pulse.statuspage.cache-ttl}.
 *
 * <p>The page is public, so traffic is not under our control. With the cache, the database sees at
 * most one set of aggregate queries per TTL per replica, however many visitors arrive. After expiry
 * one visitor refreshes the snapshot while the others keep getting the previous one.
 *
 * <p>The rendered bytes are cached, not just the data: rendering on every request let page traffic
 * take the CPU away from probing (found by {@code load/pulse.js}).
 *
 * <p>If the database is down, the last snapshot is served instead of an error: a status page is
 * needed most during an outage, and the page shows when its data was generated.
 */
@Service
class StatusService {

	/** Incidents resolved more than this long ago drop off the page. */
	static final Duration INCIDENT_HISTORY = Duration.ofDays(7);
	static final int MAX_INCIDENTS = 20;

	/** While the database is down, only one visitor per this interval waits for a connection attempt. */
	static final Duration RETRY_AFTER_FAILURE = Duration.ofSeconds(5);

	private static final Logger log = LoggerFactory.getLogger(StatusService.class);

	private final ProbingStatistics probing;
	private final IncidentHistory incidents;
	private final StatusRenderer renderer;
	private final StatusPageProperties config;
	private final Clock clock;
	private final ReentrantLock refreshLock = new ReentrantLock();
	private volatile Cached cached;

	StatusService(ProbingStatistics probing, IncidentHistory incidents, StatusRenderer renderer,
			StatusPageProperties config, Clock clock) {
		this.probing = probing;
		this.incidents = incidents;
		this.renderer = renderer;
		this.config = config;
		this.clock = clock;
	}

	RenderedStatus current() {
		var current = cached;
		if (current != null) {
			if (current.isFresh(clock.instant())) {
				return current.rendered();
			}
			if (!refreshLock.tryLock()) {
				return current.rendered(); // someone is refreshing: slightly stale beats waiting
			}
		}
		else {
			refreshLock.lock(); // nothing to serve yet
		}
		try {
			current = cached;
			if (current != null && current.isFresh(clock.instant())) {
				return current.rendered(); // another visitor refreshed while we waited
			}
			return refresh(current);
		}
		finally {
			refreshLock.unlock();
		}
	}

	private RenderedStatus refresh(Cached previous) {
		try {
			var snapshot = compute(clock.instant());
			var rendered = renderer.render(snapshot);
			cached = new Cached(rendered, snapshot.generatedAt(), snapshot.generatedAt().plus(config.cacheTtl()));
			return rendered;
		}
		catch (DataAccessException | TransactionException ex) {
			if (previous == null) {
				throw ex;
			}
			log.warn("Status refresh failed; serving the snapshot from {}: {}", previous.generatedAt(),
					ex.getMessage());
			cached = new Cached(previous.rendered(), previous.generatedAt(),
					clock.instant().plus(RETRY_AFTER_FAILURE));
			return previous.rendered();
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

	private record Cached(RenderedStatus rendered, Instant generatedAt, Instant expiresAt) {

		boolean isFresh(Instant now) {
			return now.isBefore(expiresAt);
		}

	}

}
