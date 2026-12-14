package dev.guilhermecosta.pulse.probing.internal;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * @param enabled             whether this instance runs the probe scheduler
 * @param tick                how often the scheduler looks for due targets
 * @param batchSize           maximum targets claimed per tick
 * @param maxInFlight         maximum concurrent probes per instance (bounds memory and sockets)
 * @param allowPrivateTargets allow loopback/private/link-local targets; local development only
 * @param userAgent           User-Agent header sent with every probe
 */
@Validated
@ConfigurationProperties("pulse.probing")
record ProbingProperties(
		boolean enabled,
		@NotNull Duration tick,
		@Positive int batchSize,
		@Positive int maxInFlight,
		boolean allowPrivateTargets,
		@NotBlank String userAgent) {
}
