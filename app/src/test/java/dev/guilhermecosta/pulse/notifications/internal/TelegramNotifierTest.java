package dev.guilhermecosta.pulse.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import dev.guilhermecosta.pulse.notifications.internal.Alert.Transition;

class TelegramNotifierTest {

	private static final Instant START = Instant.parse("2026-01-01T10:00:00Z");

	@Test
	void rendersDownAlert() {
		var alert = new Alert(UUID.randomUUID(), Transition.OPENED, "Checkout API", "https://shop.example.com/health",
				START, START.plusSeconds(120), "TIMEOUT", "no response within 5000 ms");

		assertThat(TelegramNotifier.render(alert)).isEqualTo("""
				🔴 <b>DOWN</b> · Checkout API
				https://shop.example.com/health
				TIMEOUT: no response within 5000 ms
				Failing since 2026-01-01 10:00:00 UTC""");
	}

	@Test
	void rendersRecoveryWithDowntime() {
		var alert = new Alert(UUID.randomUUID(), Transition.RESOLVED, "Checkout API",
				"https://shop.example.com/health", START, START.plusSeconds(3_840), null, null);

		assertThat(TelegramNotifier.render(alert)).endsWith("Down for 1h 4m");
	}

	@Test
	void escapesUserControlledText() {
		var alert = new Alert(UUID.randomUUID(), Transition.OPENED, "<b>fake</b> & co",
				"https://example.com/?a=1&b=<script>", START, START, "UNEXPECTED_STATUS", "got <500>");

		var text = TelegramNotifier.render(alert);

		assertThat(text).contains("&lt;b&gt;fake&lt;/b&gt; &amp; co")
			.contains("a=1&amp;b=&lt;script&gt;")
			.contains("got &lt;500&gt;")
			.doesNotContain("<script>");
	}

	@Test
	void configurationNeverPrintsTheToken() {
		var token = UUID.randomUUID().toString();
		var telegram = new NotificationsProperties.Telegram(token, "4242", URI.create("https://api.telegram.org"));

		assertThat(telegram.toString()).doesNotContain(token).contains("******");
	}

}
