package dev.guilhermecosta.pulse.probing;

import java.time.Instant;
import java.util.UUID;

/**
 * Published once when a target that was failing succeeds again (DOWN → UP transition).
 *
 * @param checkedAt    when the successful probe ran
 * @param failingSince when the run of failures that just ended started
 * @param failedProbes how many consecutive probes failed before this recovery
 */
public record ProbeRecovered(UUID monitorId, Instant checkedAt, Instant failingSince, int failedProbes) {
}
