package dev.guilhermecosta.pulse.statuspage.internal;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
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

import dev.guilhermecosta.pulse.TestcontainersConfiguration;

/** The public page and API rendered from real probe data, plus the security properties of the page. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = { "pulse.probing.allow-private-targets=true", "pulse.probing.tick=100ms",
				"pulse.statuspage.cache-ttl=0s", "pulse.statuspage.title=Acme status" })
@Import(TestcontainersConfiguration.class)
@DirtiesContext
class StatusPageIT {

	static final WireMockServer stub = new WireMockServer(options().dynamicPort());

	@Value("${local.server.port}")
	int port;

	@Autowired
	JdbcClient jdbc;

	RestClient http;

	@BeforeAll
	static void startStub() {
		stub.start();
		stub.stubFor(get("/ok").willReturn(aResponse().withStatus(200)));
		stub.stubFor(get("/broken").willReturn(aResponse().withStatus(500)));
	}

	@AfterAll
	static void stopStub() {
		stub.stop();
	}

	@BeforeEach
	void setUp() {
		jdbc.sql("TRUNCATE monitor, probe_target, check_result, check_rollup_hourly, incident, "
				+ "incident_monitor_state, notification_delivery, event_publication").update();
		http = RestClient.create("http://localhost:" + port);
	}

	@Test
	void emptyStateWhenNoMonitorsExist() {
		var html = http.get().uri("/").retrieve().body(String.class);

		assertThat(html).contains("<title>Acme status</title>").contains("No monitors configured yet");
	}

	@Test
	void showsLiveStatusWithoutLeakingUrlsOrInjectingMarkup() {
		createMonitor("Checkout API", "/ok");
		createMonitor("Search <script>alert(1)</script>", "/broken");
		awaitApi(status -> "DEGRADED".equals(status.get("overall")));

		var response = http.get().uri("/").retrieve().toEntity(String.class);
		var html = response.getBody();

		assertThat(response.getHeaders().getContentType().isCompatibleWith(MediaType.TEXT_HTML)).isTrue();
		assertThat(html).contains("Checkout API")
			.contains("Degraded performance")
			.contains("Search &lt;script&gt;alert(1)&lt;/script&gt;")
			.doesNotContain("<script>alert(1)</script>")
			.as("monitored URLs may be internal and are never shown publicly")
			.doesNotContain(stub.baseUrl())
			.doesNotContain("/broken");
		assertThat(response.getHeaders().getFirst("Content-Security-Policy")).contains("script-src 'self'")
			.doesNotContain("unsafe-inline");
		assertThat(response.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
		assertThat(response.getHeaders().getCacheControl()).contains("public");
	}

	@Test
	void jsonApiExposesTheSameSnapshot() {
		createMonitor("Checkout API", "/ok");

		var status = awaitApi(s -> components(s).stream().anyMatch(c -> "OPERATIONAL".equals(c.get("status"))));

		assertThat(status).containsEntry("overall", "ALL_OPERATIONAL").containsEntry("sloTarget", 0.999);
		assertThat(components(status)).singleElement().satisfies(component -> {
			assertThat(component).containsEntry("name", "Checkout API").containsEntry("uptime24h", 1.0);
			assertThat(component).doesNotContainKey("url");
			assertThat((List<?>) component.get("days")).hasSize(30);
		});
	}

	@Test
	void fragmentAndStaticAssetsAreServed() {
		var fragment = http.get().uri("/status/fragment").retrieve().body(String.class);

		assertThat(fragment).contains("id=\"status-content\"").doesNotContain("<html");
		assertThat(http.get().uri("/js/status.js").retrieve().toEntity(String.class).getStatusCode().is2xxSuccessful())
			.isTrue();
		assertThat(http.get().uri("/css/status.css").retrieve().toEntity(String.class).getStatusCode().is2xxSuccessful())
			.isTrue();
	}

	private void createMonitor(String name, String path) {
		http.post().uri("/api/monitors").contentType(MediaType.APPLICATION_JSON)
			.body(Map.of("name", name, "url", stub.baseUrl() + path, "intervalSeconds", 10, "timeoutMs", 1_000))
			.retrieve().toBodilessEntity();
	}

	private Map<String, Object> awaitApi(java.util.function.Predicate<Map<String, Object>> condition) {
		return await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(200))
			.until(() -> http.get().uri("/api/status").retrieve()
				.body(new ParameterizedTypeReference<Map<String, Object>>() {
				}), condition);
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> components(Map<String, Object> status) {
		return (List<Map<String, Object>>) status.get("components");
	}

}
