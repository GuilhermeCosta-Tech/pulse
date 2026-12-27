package dev.guilhermecosta.pulse.notifications.internal;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import com.github.tomakehurst.wiremock.WireMockServer;

import dev.guilhermecosta.pulse.notifications.internal.Alert.Transition;

class DiscordNotifierTest {

	private static final Instant START = Instant.parse("2026-01-01T10:00:00Z");

	/** Stands in for the secret part of a webhook URL. */
	private static final String SECRET = UUID.randomUUID().toString();

	private final WireMockServer discord = new WireMockServer(options().dynamicPort());

	@BeforeEach
	void start() {
		discord.start();
	}

	@AfterEach
	void stop() {
		discord.stop();
	}

	@Test
	void postsToTheWebhookWithMentionsAndPreviewsDisabled() throws NotificationException {
		discord.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(204)));

		notifier(discord.baseUrl()).send(opened("Checkout", "https://shop.example.com/health"));

		discord.verify(1, postRequestedFor(urlEqualTo("/api/webhooks/42/" + SECRET)).withRequestBody(equalToJson(
				"{\"flags\": 4, \"allowed_mentions\": {\"parse\": []}}", true, true)));
	}

	@Test
	void rendersAlertsWithoutInterpretingUserText() {
		var down = DiscordNotifier.render(opened("@everyone **[x](http://evil)**", "https://example.com/a_b_c"));

		assertThat(down).contains("**DOWN** · \\@everyone \\*\\*\\[x\\]\\(http\\://evil\\)\\*\\*")
			.contains("`https://example.com/a_b_c`")
			.contains("TIMEOUT: no response")
			.contains("Failing since <t:" + START.getEpochSecond() + ":f>");
	}

	@Test
	void staysWithinDiscordsMessageLimit() {
		var alert = new Alert(UUID.randomUUID(), Transition.OPENED, "#".repeat(100),
				"https://example.com/" + "a".repeat(2_000), START, START, "CONNECTION_ERROR", "x".repeat(512));

		assertThat(DiscordNotifier.render(alert)).hasSizeLessThan(2_000);
	}

	@Test
	void waitsAsLongAsDiscordAsksWhenRateLimited() {
		discord.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(429)
			.withHeader("Content-Type", "application/json")
			.withBody("{\"message\": \"You are being rate limited.\", \"retry_after\": 64.57}")));

		var failure = failure(discord.baseUrl());

		assertThat(failure.isPermanent()).isFalse();
		assertThat(failure.retryAfter()).isEqualTo(Duration.ofSeconds(65));
	}

	@Test
	void deletedWebhookIsPermanentAndServerErrorsAreNot() {
		discord.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(404)
			.withHeader("Content-Type", "application/json").withBody("{\"message\": \"Unknown Webhook\"}")));
		assertThat(failure(discord.baseUrl())).satisfies(ex -> {
			assertThat(ex.isPermanent()).isTrue();
			assertThat(ex).hasMessage("Discord returned 404: Unknown Webhook");
		});

		discord.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(503).withBody("<html>")));
		assertThat(failure(discord.baseUrl()).isPermanent()).isFalse();
	}

	@Test
	void neverExposesTheWebhookUrl() {
		assertThat(failure("http://localhost:9")).hasMessageNotContaining(SECRET);
		assertThat(new NotificationsProperties.Discord("https://discord.com/" + SECRET).toString())
			.doesNotContain(SECRET);
	}

	private static NotificationException failure(String baseUrl) {
		return catchThrowableOfType(NotificationException.class,
				() -> notifier(baseUrl).send(opened("Checkout", "https://example.com")));
	}

	private static DiscordNotifier notifier(String baseUrl) {
		return new DiscordNotifier(RestClient.builder(),
				new NotificationsProperties.Discord(baseUrl + "/api/webhooks/42/" + SECRET));
	}

	private static Alert opened(String name, String url) {
		return new Alert(UUID.randomUUID(), Transition.OPENED, name, url, START, START.plusSeconds(120), "TIMEOUT",
				"no response within 5000 ms");
	}

}
