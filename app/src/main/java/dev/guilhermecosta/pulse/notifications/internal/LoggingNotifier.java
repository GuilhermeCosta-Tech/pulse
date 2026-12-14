package dev.guilhermecosta.pulse.notifications.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Fallback channel when none is configured, so local development shows alerts without any setup. */
class LoggingNotifier implements Notifier {

	private static final Logger log = LoggerFactory.getLogger(LoggingNotifier.class);

	@Override
	public String channel() {
		return "log";
	}

	@Override
	public void send(Alert alert) {
		switch (alert.transition()) {
			case OPENED -> log.warn("ALERT DOWN: {} ({}) - {}: {}", alert.monitorName(), alert.url(), alert.reason(),
					alert.detail());
			case RESOLVED -> log.info("ALERT RECOVERED: {} ({}) after {}", alert.monitorName(), alert.url(),
					alert.downtimeText());
		}
	}

}
