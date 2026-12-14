package dev.guilhermecosta.pulse;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Re-dispatches event publications whose listener failed (e.g. a notification channel was down),
 * completing the outbox's at-least-once guarantee. Listeners decide for themselves whether a retry
 * is due yet (notifications apply their own backoff), so this can run often and on every replica.
 */
@Component
@ConditionalOnBooleanProperty(name = "pulse.events.resubmission.enabled", matchIfMissing = true)
class FailedEventResubmitter {

	private final FailedEventPublications failed;
	private final ResubmissionOptions options;

	FailedEventResubmitter(FailedEventPublications failed,
			@Value("${pulse.events.resubmission.min-age}") Duration minAge) {
		this.failed = failed;
		this.options = ResubmissionOptions.defaults().withMinAge(minAge);
	}

	@Scheduled(fixedDelayString = "${pulse.events.resubmission.interval}")
	void resubmit() {
		failed.resubmit(options);
	}

}
