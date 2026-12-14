package dev.guilhermecosta.pulse.probing;

import java.time.Instant;
import java.util.UUID;

/**
 * Current health of an active (enabled, not deleted) monitor as seen by probing.
 *
 * @param lastCheckedAt       {@code null} if never probed yet
 * @param consecutiveFailures 0 when the last probe succeeded
 * @param failingSince        start of the current failure run, or {@code null}
 */
public record TargetHealth(UUID monitorId, String name, Instant lastCheckedAt, int consecutiveFailures,
		Instant failingSince) {
}
