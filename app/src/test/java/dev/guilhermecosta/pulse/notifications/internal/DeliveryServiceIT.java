package dev.guilhermecosta.pulse.notifications.internal;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

import com.github.tomakehurst.wiremock.WireMockServer;

import dev.guilhermecosta.pulse.MutableClock;
import dev.guilhermecosta.pulse.TestDatabase;
import dev.guilhermecosta.pulse.TestcontainersConfiguration;
import dev.guilhermecosta.pulse.notifications.internal.Alert.Transition;
import dev.guilhermecosta.pulse.notifications.internal.DeliveryService.Result;

@SpringBootTest(properties = { "pulse.probing.enabled=false", "pulse.events.resubmission.enabled=false",
		"pulse.notifications.delivery.max-attempts=3", "pulse.notifications.delivery.initial-backoff=10s",
		"pulse.notifications.delivery.max-backoff=60s", "pulse.notifications.delivery.lease=30s" })
@Import({ TestcontainersConfiguration.class, DeliveryServiceIT.ClockConfiguration.class })
class DeliveryServiceIT {

	static final WireMockServer telegram = new WireMockServer(options().dynamicPort());

	/** Random, runtime-generated: no credential-like literal in the repository. */
	static final String BOT_TOKEN = Math.abs(UUID.randomUUID().getMostSignificantBits()) + ":"
			+ UUID.randomUUID().toString().replace("-", "");

	@TestConfiguration(proxyBeanMethods = false)
	static class ClockConfiguration {

		@Bean
		@Primary
		MutableClock testClock() {
			return new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
		}

	}

	@Autowired
	DeliveryService deliveries;

	@Autowired
	MutableClock clock;

	@Autowired
	JdbcClient jdbc;

	TelegramNotifier notifier;

	Alert alert;

	@BeforeAll
	static void startTelegram() {
		telegram.start();
	}

	@AfterAll
	static void stopTelegram() {
		telegram.stop();
	}

	@BeforeEach
	void setUp() {
		telegram.resetAll();
		TestDatabase.clear(jdbc);
		notifier = notifierFor(URI.create(telegram.baseUrl()));
		alert = new Alert(UUID.randomUUID(), Transition.OPENED, "API", "https://api.example.com",
				clock.instant().minusSeconds(120), clock.instant(), "TIMEOUT", "no response within 1000 ms");
	}

	@Test
	void sendsOnceAndSkipsRedeliveries() {
		telegram.stubFor(post(anyUrl()).willReturn(okJson("{\"ok\": true}")));

		assertThat(deliveries.deliver(alert, notifier)).isEqualTo(Result.DONE);
		assertThat(deliveries.deliver(alert, notifier)).isEqualTo(Result.DONE);

		telegram.verify(1, postRequestedFor(urlPathMatching("/bot.+/sendMessage")));
		assertThat(status()).isEqualTo("SENT");
	}

	@Test
	void retriesTransientFailuresWithBackoff() {
		telegram.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(502)));

		assertThat(deliveries.deliver(alert, notifier)).isEqualTo(Result.RETRY_LATER);
		assertThat(deliveries.deliver(alert, notifier)).as("backoff not elapsed").isEqualTo(Result.RETRY_LATER);
		telegram.verify(1, postRequestedFor(anyUrl()));

		telegram.stubFor(post(anyUrl()).willReturn(okJson("{\"ok\": true}")));
		clock.advance(Duration.ofSeconds(10));

		assertThat(deliveries.deliver(alert, notifier)).isEqualTo(Result.DONE);
		telegram.verify(2, postRequestedFor(anyUrl()));
		assertThat(status()).isEqualTo("SENT");
	}

	@Test
	void honoursRetryAfterWhenRateLimited() {
		telegram.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(429)
			.withHeader("Content-Type", "application/json")
			.withBody("{\"ok\": false, \"error_code\": 429, \"description\": \"Too Many Requests\", "
					+ "\"parameters\": {\"retry_after\": 45}}")));

		deliveries.deliver(alert, notifier);
		clock.advance(Duration.ofSeconds(10)); // regular backoff elapsed, but Telegram asked for 45 s
		deliveries.deliver(alert, notifier);
		telegram.verify(1, postRequestedFor(anyUrl()));

		clock.advance(Duration.ofSeconds(35));
		deliveries.deliver(alert, notifier);
		telegram.verify(2, postRequestedFor(anyUrl()));
	}

	@Test
	void abandonsImmediatelyOnPermanentErrors() {
		telegram.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(400)
			.withHeader("Content-Type", "application/json")
			.withBody("{\"ok\": false, \"error_code\": 400, \"description\": \"Bad Request: chat not found\"}")));

		assertThat(deliveries.deliver(alert, notifier)).isEqualTo(Result.DONE);

		assertThat(status()).isEqualTo("ABANDONED");
		assertThat(lastError()).contains("chat not found");
	}

	@Test
	void abandonsAfterMaxAttempts() {
		telegram.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(500)));

		assertThat(deliveries.deliver(alert, notifier)).isEqualTo(Result.RETRY_LATER);
		clock.advance(Duration.ofSeconds(10));
		assertThat(deliveries.deliver(alert, notifier)).isEqualTo(Result.RETRY_LATER);
		clock.advance(Duration.ofSeconds(20));
		assertThat(deliveries.deliver(alert, notifier)).as("3rd and last attempt").isEqualTo(Result.DONE);

		assertThat(status()).isEqualTo("ABANDONED");
		telegram.verify(3, postRequestedFor(anyUrl()));
	}

	@Test
	void concurrentWorkersSendOnlyOnce() throws Exception {
		telegram.stubFor(post(anyUrl()).willReturn(okJson("{\"ok\": true}").withFixedDelay(300)));

		Callable<Result> worker = () -> deliveries.deliver(alert, notifier);
		try (var executor = Executors.newFixedThreadPool(4)) {
			var futures = executor.invokeAll(java.util.List.of(worker, worker, worker, worker));
			for (var future : futures) {
				future.get();
			}
		}

		telegram.verify(1, postRequestedFor(anyUrl()));
	}

	@Test
	void takesOverADeliveryWhoseWorkerDied() {
		telegram.stubFor(post(anyUrl()).willReturn(okJson("{\"ok\": true}")));
		// A replica claimed the delivery and crashed before sending: the row is stuck in SENDING.
		jdbc.sql("""
				INSERT INTO notification_delivery (incident_id, transition, channel, status, attempts,
				                                   next_attempt_at, lease_until, created_at)
				VALUES (:id, 'OPENED', 'telegram', 'SENDING', 1, :now, :lease, :now)
				""")
			.param("id", alert.incidentId())
			.param("now", clock.instant().atOffset(java.time.ZoneOffset.UTC))
			.param("lease", clock.instant().plusSeconds(30).atOffset(java.time.ZoneOffset.UTC))
			.update();

		assertThat(deliveries.deliver(alert, notifier)).as("lease still valid").isEqualTo(Result.RETRY_LATER);
		telegram.verify(0, postRequestedFor(anyUrl()));

		clock.advance(Duration.ofSeconds(31));

		assertThat(deliveries.deliver(alert, notifier)).isEqualTo(Result.DONE);
		telegram.verify(1, postRequestedFor(anyUrl()));
		assertThat(status()).isEqualTo("SENT");
	}

	@Test
	void networkErrorsNeverExposeTheBotToken() {
		var unreachable = notifierFor(URI.create("http://localhost:9"));

		assertThat(deliveries.deliver(alert, unreachable)).isEqualTo(Result.RETRY_LATER);

		assertThat(lastError()).isNotBlank().doesNotContain(BOT_TOKEN);
	}

	private static TelegramNotifier notifierFor(URI baseUrl) {
		return new TelegramNotifier(RestClient.builder(),
				new NotificationsProperties.Telegram(BOT_TOKEN, "4242", baseUrl));
	}

	private String status() {
		return jdbc.sql("SELECT status FROM notification_delivery WHERE incident_id = ?").param(alert.incidentId())
			.query(String.class).single();
	}

	private String lastError() {
		return jdbc.sql("SELECT last_error FROM notification_delivery WHERE incident_id = ?")
			.param(alert.incidentId()).query(String.class).single();
	}

}
