package dev.guilhermecosta.pulse.notifications.internal;

import java.net.URI;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

@Validated
@ConfigurationProperties("pulse.notifications")
record NotificationsProperties(@Valid @NotNull Telegram telegram, @Valid @NotNull Discord discord,
		@Valid @NotNull Delivery delivery) {

	/**
	 * Telegram channel. Enabled when both {@code botToken} and {@code chatId} are set; provide them
	 * through environment variables or a secret store, never in committed configuration.
	 */
	record Telegram(String botToken, String chatId, @NotNull URI apiBaseUrl) {

		boolean isConfigured() {
			return botToken != null && !botToken.isBlank() && chatId != null && !chatId.isBlank();
		}

		/** Never print the token, e.g. if configuration gets logged. */
		@Override
		public String toString() {
			return "Telegram[botToken=" + (isConfigured() ? "******" : "<unset>") + ", chatId=" + chatId
					+ ", apiBaseUrl=" + apiBaseUrl + "]";
		}

	}

	/** Discord channel. Enabled when {@code webhookUrl} is set; the URL is a secret, like the Telegram token. */
	record Discord(String webhookUrl) {

		boolean isConfigured() {
			return webhookUrl != null && !webhookUrl.isBlank();
		}

		/** Never print the webhook URL, e.g. if configuration gets logged. */
		@Override
		public String toString() {
			return "Discord[webhookUrl=" + (isConfigured() ? "******" : "<unset>") + "]";
		}

	}

	/**
	 * @param maxAttempts    attempts before a delivery is abandoned
	 * @param initialBackoff wait after the first failure; doubles on each further failure
	 * @param maxBackoff     cap for the backoff
	 * @param lease          how long an attempt may run before another worker may take it over
	 */
	record Delivery(@Positive int maxAttempts, @NotNull Duration initialBackoff, @NotNull Duration maxBackoff,
			@NotNull Duration lease) {
	}

}
