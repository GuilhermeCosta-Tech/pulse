package dev.guilhermecosta.pulse.incidents.internal;

import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;

/** Open incidents, read from the database on each scrape (same value on every replica: use {@code max}). */
@Component
class IncidentMetrics implements MeterBinder {

	private final IncidentRepository incidents;

	IncidentMetrics(IncidentRepository incidents) {
		this.incidents = incidents;
	}

	@Override
	public void bindTo(MeterRegistry registry) {
		Gauge.builder("pulse.incidents.open", incidents, IncidentRepository::countOpen)
			.description("Incidents currently open")
			.register(registry);
	}

}
