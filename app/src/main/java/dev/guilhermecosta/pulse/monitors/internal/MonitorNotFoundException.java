package dev.guilhermecosta.pulse.monitors.internal;

import java.util.UUID;

class MonitorNotFoundException extends RuntimeException {

	MonitorNotFoundException(UUID id) {
		super("Monitor " + id + " not found");
	}

}
