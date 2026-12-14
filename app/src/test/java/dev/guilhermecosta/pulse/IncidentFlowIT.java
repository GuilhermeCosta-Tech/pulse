package dev.guilhermecosta.pulse;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;

/**
 * The whole M2 flow through the real application: probing → incidents → notifications, across
 * asynchronous listeners and the event publication registry, including a failed Telegram call that
 * is retried by resubmitting the failed publication.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = { "pulse.probing.allow-private-targets=true", "pulse.probing.tick=100ms",
				"pulse.incidents.failure-threshold=2", "pulse.events.resubmission.interval=300ms",
				"pulse.events.resubmission.min-age=0s", "pulse.notifications.delivery.initial-backoff=200ms" })
@Import(TestcontainersConfiguration.class)
@DirtiesContext
class IncidentFlowIT {

	static final WireMockServer stub = new WireMockServer(options().dynamicPort());

	static {
		stub.start();
	}

	@DynamicPropertySource
	static void telegram(DynamicPropertyRegistry registry) {
		registry.add("pulse.notifications.telegram.api-base-url", stub::baseUrl);
		registry.add("pulse.notifications.telegram.bot-token",
				() -> Math.abs(UUID.randomUUID().getMostSignificantBits()) + ":" + UUID.randomUUID());
		registry.add("pulse.notifications.telegram.chat-id", () -> "4242");
	}

	@AfterAll
	static void stopStub() {
		stub.stop();
	}

	@Value("${local.server.port}")
	int port;

	@Autowired
	JdbcClient jdbc;

	@BeforeEach
	void cleanSlate() {
		// Other test classes leave monitors behind; this context's scheduler would probe them too.
		jdbc.sql("TRUNCATE monitor, probe_target, check_result, incident, incident_monitor_state, "
				+ "notification_delivery, event_publication").update();
	}

	@Test
	void failingMonitorPagesOnceAndRecoveryIsAnnounced() {
		var http = RestClient.create("http://localhost:" + port);
		stub.stubFor(get("/service").willReturn(aResponse().withStatus(503)));
		// Telegram fails once, then accepts: the alert must still arrive, exactly once.
		stub.stubFor(post(urlPathMatching("/bot.+/sendMessage")).inScenario("telegram")
			.whenScenarioStateIs(STARTED).willReturn(aResponse().withStatus(500)).willSetStateTo("healthy"));
		stub.stubFor(post(urlPathMatching("/bot.+/sendMessage")).inScenario("telegram")
			.whenScenarioStateIs("healthy").willReturn(okJson("{\"ok\": true}")));

		var monitor = new HashMap<String, Object>(Map.of("name", "Checkout", "url", stub.baseUrl() + "/service",
				"intervalSeconds", 10, "timeoutMs", 1_000));
		var id = (String) http.post().uri("/api/monitors").contentType(MediaType.APPLICATION_JSON).body(monitor)
			.retrieve().body(Map.class).get("id");

		// Probe 1 fails on creation; editing the monitor makes it due again, so probe 2 runs right away.
		awaitChecks(http, id, 1);
		touch(http, id, monitor);
		awaitChecks(http, id, 2);

		await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
			assertThat(deliveryStatuses()).containsExactly("SENT");
		});
		// The first call failed with 500 and was retried: 2 calls, 1 delivered alert.
		stub.verify(2, telegramMessage("DOWN"));

		stub.stubFor(get("/service").willReturn(aResponse().withStatus(200)));
		touch(http, id, monitor);

		await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> stub.verify(1, telegramMessage("RECOVERED")));
		List<Map<String, Object>> incidents = http.get().uri("/api/incidents?monitorId={id}", id).retrieve()
			.body(new ParameterizedTypeReference<>() {
			});
		assertThat(incidents).singleElement().satisfies(incident -> {
			assertThat(incident).containsEntry("status", "RESOLVED").containsEntry("resolution", "RECOVERED");
			assertThat(incident).containsEntry("failureReason", "UNEXPECTED_STATUS");
		});
	}

	private static RequestPatternBuilder telegramMessage(String kind) {
		return postRequestedFor(urlPathMatching("/bot.+/sendMessage")).withRequestBody(containing(kind))
			.withRequestBody(containing("Checkout"));
	}

	/** Re-saves the monitor unchanged: bumps its version, which makes probing schedule it immediately. */
	private static void touch(RestClient http, String id, Map<String, Object> monitor) {
		var current = http.get().uri("/api/monitors/{id}", id).retrieve().body(Map.class);
		monitor.put("version", current.get("version"));
		http.put().uri("/api/monitors/{id}", id).contentType(MediaType.APPLICATION_JSON).body(monitor).retrieve()
			.toBodilessEntity();
	}

	private static void awaitChecks(RestClient http, String id, int count) {
		await().atMost(Duration.ofSeconds(15)).until(() -> http.get().uri("/api/monitors/{id}/checks", id).retrieve()
			.body(List.class).size() >= count);
	}

	private List<String> deliveryStatuses() {
		return jdbc.sql("SELECT status FROM notification_delivery WHERE transition = 'OPENED'").query(String.class)
			.list();
	}

}
