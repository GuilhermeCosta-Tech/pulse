package dev.guilhermecosta.pulse.probing.internal;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
import org.springframework.web.client.RestClient;

import com.github.tomakehurst.wiremock.WireMockServer;

import dev.guilhermecosta.pulse.TestDatabase;
import dev.guilhermecosta.pulse.TestAdmin;
import dev.guilhermecosta.pulse.TestcontainersConfiguration;

/**
 * End to end: create monitors through the API, let the scheduler probe a stub server, and read the
 * results back through the API. Exercises the event flow monitors → probing as well.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = { "pulse.probing.allow-private-targets=true", "pulse.probing.tick=100ms" })
@Import({ TestcontainersConfiguration.class, TestAdmin.class })
@DirtiesContext // stop this context's scheduler once done, so it cannot interfere with other test classes
class ProbingIT {

	static final WireMockServer stub = new WireMockServer(options().dynamicPort());

	@Value("${local.server.port}")
	int port;

	@Autowired
	JdbcClient jdbc;

	RestClient http;

	@BeforeAll
	static void startStub() {
		stub.start();
		stub.stubFor(get("/healthy").willReturn(aResponse().withStatus(200)));
		stub.stubFor(get("/broken").willReturn(aResponse().withStatus(500)));
		stub.stubFor(get("/slow").willReturn(aResponse().withStatus(200).withFixedDelay(2_000)));
	}

	@AfterAll
	static void stopStub() {
		stub.stop();
	}

	@BeforeEach
	void setUp() {
		TestDatabase.clear(jdbc);
		http = TestAdmin.http(port).build();
	}

	@Test
	void healthyEndpointIsUp() {
		var id = createMonitor("/healthy", 1_000);

		var check = awaitFirstCheck(id);

		assertThat(check).containsEntry("outcome", "UP").containsEntry("statusCode", 200);
		assertThat(check.get("failureReason")).isNull();
		stub.verify(getRequestedFor(urlEqualTo("/healthy")).withHeader("User-Agent", containing("Pulse/")));
	}

	@Test
	void unexpectedStatusIsDown() {
		var id = createMonitor("/broken", 1_000);

		var check = awaitFirstCheck(id);

		assertThat(check).containsEntry("outcome", "DOWN")
			.containsEntry("failureReason", "UNEXPECTED_STATUS")
			.containsEntry("statusCode", 500);
	}

	@Test
	void slowEndpointTimesOut() {
		var id = createMonitor("/slow", 300);

		var check = awaitFirstCheck(id);

		assertThat(check).containsEntry("outcome", "DOWN").containsEntry("failureReason", "TIMEOUT");
		// The probe gave up at the monitor's timeout instead of waiting for the 2 s response.
		// Lower bound is loose: timer granularity and ms truncation can report e.g. 299 ms.
		assertThat(((Number) check.get("latencyMs")).intValue()).isBetween(250, 1_500);
	}

	@Test
	void unreachableEndpointIsConnectionError() {
		// Port 9 (discard) on localhost is closed in test environments: connection refused.
		var id = createMonitor("http://localhost:9/", 1_000);

		var check = awaitFirstCheck(id);

		assertThat(check).containsEntry("outcome", "DOWN").containsEntry("failureReason", "CONNECTION_ERROR");
	}

	private String createMonitor(String pathOrUrl, int timeoutMs) {
		var url = pathOrUrl.startsWith("http") ? pathOrUrl : stub.baseUrl() + pathOrUrl;
		var body = Map.<String, Object>of("name", "test " + url, "url", url, "intervalSeconds", 10, "timeoutMs",
				timeoutMs);
		var created = http.post().uri("/api/monitors").contentType(MediaType.APPLICATION_JSON).body(body).retrieve()
			.body(new ParameterizedTypeReference<Map<String, Object>>() {
			});
		return (String) created.get("id");
	}

	private Map<String, Object> awaitFirstCheck(String monitorId) {
		return await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(100)).until(() -> {
			List<Map<String, Object>> checks = http.get().uri("/api/monitors/{id}/checks", monitorId).retrieve()
				.body(new ParameterizedTypeReference<>() {
				});
			return checks.isEmpty() ? null : checks.getFirst();
		}, check -> check != null);
	}

}
