package dev.guilhermecosta.pulse.probing.internal;

import java.util.UUID;

import dev.guilhermecosta.pulse.monitors.ProbeMethod;

/** A target claimed for probing: everything needed to execute one probe. */
record ProbeTarget(UUID monitorId, String url, ProbeMethod method, int expectedStatus, int timeoutMs) {
}
