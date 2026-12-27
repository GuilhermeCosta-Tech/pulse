package dev.guilhermecosta.pulse.probing.internal;

import java.time.Duration;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * @param rawResults how long individual probe results are kept; p95 latency reads the last 24 h
 * @param rollups    how long hourly rollups are kept; the status page shows up to 90 days
 * @param interval   how often expired rows are deleted
 * @param batchSize  rows deleted per statement, so locks and WAL bursts stay small
 */
@Validated
@ConfigurationProperties("pulse.probing.retention")
record RetentionProperties(
		@NotNull @DurationMin(days = 2) Duration rawResults,
		@NotNull @DurationMin(days = 91) Duration rollups,
		@NotNull Duration interval,
		@Positive int batchSize) {
}
