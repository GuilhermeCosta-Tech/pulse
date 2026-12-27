package dev.guilhermecosta.pulse.probing.internal;

import java.time.Clock;
import java.util.function.IntSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes expired probe data, so the database stays bounded by the number of monitors instead of
 * growing forever. Availability survives raw results because it is read from the hourly rollups.
 *
 * <p>Every batch is its own short transaction. Replicas may run this at the same time: they skip
 * each other's locked rows, so no leader or lock is needed.
 */
@Component
class RetentionJob {

	private static final Logger log = LoggerFactory.getLogger(RetentionJob.class);

	private final RetentionRepository expired;
	private final RetentionProperties config;
	private final Clock clock;

	RetentionJob(RetentionRepository expired, RetentionProperties config, Clock clock) {
		this.expired = expired;
		this.config = config;
		this.clock = clock;
	}

	@Scheduled(initialDelayString = "${pulse.probing.retention.interval}",
			fixedDelayString = "${pulse.probing.retention.interval}")
	void deleteExpired() {
		var now = clock.instant();
		int results = drain(() -> expired.deleteResultsBefore(now.minus(config.rawResults()), config.batchSize()));
		int rollups = drain(() -> expired.deleteRollupsBefore(now.minus(config.rollups()), config.batchSize()));
		if (results + rollups > 0) {
			log.info("Retention deleted {} probe results and {} hourly rollups", results, rollups);
		}
	}

	private int drain(IntSupplier deleteBatch) {
		int total = 0;
		int deleted;
		do {
			deleted = deleteBatch.getAsInt();
			total += deleted;
		}
		while (deleted == config.batchSize() && !Thread.currentThread().isInterrupted());
		return total;
	}

}
