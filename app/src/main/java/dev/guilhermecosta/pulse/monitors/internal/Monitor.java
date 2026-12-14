package dev.guilhermecosta.pulse.monitors.internal;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.relational.core.mapping.Table;

import dev.guilhermecosta.pulse.monitors.MonitorDeleted;
import dev.guilhermecosta.pulse.monitors.MonitorUpserted;
import dev.guilhermecosta.pulse.monitors.ProbeMethod;

/**
 * Monitor aggregate. Immutable; changes produce a new instance.
 *
 * <p>{@code version} drives optimistic locking (concurrent updates fail instead of silently
 * overwriting each other) and is propagated in events so consumers can discard stale ones.
 */
@Table("monitor")
record Monitor(
		@Id UUID id,
		String name,
		String url,
		ProbeMethod method,
		int expectedStatus,
		int intervalSeconds,
		int timeoutMs,
		boolean enabled,
		Instant createdAt,
		Instant updatedAt,
		@Version Long version) {

	static Monitor create(MonitorSpec spec, Instant now) {
		return new Monitor(UUID.randomUUID(), spec.name(), spec.url(), spec.method(), spec.expectedStatus(),
				spec.intervalSeconds(), spec.timeoutMs(), spec.enabled(), now, now, null);
	}

	/** Applies a full replacement, keeping identity and creation time. */
	Monitor update(MonitorSpec spec, long expectedVersion, Instant now) {
		return new Monitor(id, spec.name(), spec.url(), spec.method(), spec.expectedStatus(), spec.intervalSeconds(),
				spec.timeoutMs(), spec.enabled(), createdAt, now, expectedVersion);
	}

	MonitorUpserted toUpsertedEvent() {
		return new MonitorUpserted(id, name, url, method, expectedStatus, intervalSeconds, timeoutMs, enabled, version);
	}

	MonitorDeleted toDeletedEvent() {
		return new MonitorDeleted(id, version + 1);
	}

}
