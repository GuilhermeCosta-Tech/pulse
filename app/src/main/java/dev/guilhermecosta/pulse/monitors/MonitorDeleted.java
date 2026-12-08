package dev.guilhermecosta.pulse.monitors;

import java.util.UUID;

/**
 * Published when a monitor is deleted.
 *
 * @param version strictly greater than any version previously published for this monitor, so a
 *                late {@link MonitorUpserted} can never resurrect a deleted monitor
 */
public record MonitorDeleted(UUID monitorId, long version) {
}
