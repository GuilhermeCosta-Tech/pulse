package dev.guilhermecosta.pulse;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.web.client.RestClient;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Failure mode: the database goes away and comes back while Pulse is running. The status page must
 * stay up, the process must not be restarted, and probing must resume by itself.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = { "pulse.probing.allow-private-targets=true", "pulse.probing.tick=100ms",
				"pulse.statuspage.cache-ttl=0s" })
@Import({ TestcontainersConfiguration.class, TestAdmin.class, DatabaseOutageIT.ProxiedDatabase.class })
@DirtiesContext
class DatabaseOutageIT {

	static final WireMockServer stub = new WireMockServer(options().dynamicPort());

	static {
		stub.start();
		stub.stubFor(get(anyUrl()).willReturn(aResponse().withStatus(200)));
	}

	/** Puts a proxy between the application and the shared test database. */
	@TestConfiguration(proxyBeanMethods = false)
	static class ProxiedDatabase {

		@Bean
		TcpProxy databaseProxy(Environment env) {
			var uri = URI.create(env.getRequiredProperty("spring.datasource.url").substring("jdbc:".length()));
			return new TcpProxy(uri.getHost(), uri.getPort());
		}

		@Bean
		HikariDataSource dataSource(Environment env, TcpProxy proxy) {
			var uri = URI.create(env.getRequiredProperty("spring.datasource.url").substring("jdbc:".length()));
			var dataSource = new HikariDataSource();
			dataSource.setJdbcUrl("jdbc:postgresql://localhost:" + proxy.port() + uri.getPath());
			dataSource.setUsername(env.getRequiredProperty("spring.datasource.username"));
			dataSource.setPassword(env.getRequiredProperty("spring.datasource.password"));
			dataSource.setConnectionTimeout(500);
			return dataSource;
		}

	}

	@AfterAll
	static void stopStub() {
		stub.stop();
	}

	@Value("${local.server.port}")
	int port;

	@Autowired
	TcpProxy database;

	@Autowired
	Environment env;

	@Test
	void statusPageSurvivesAndProbingResumes() {
		var direct = JdbcClient.create(new DriverManagerDataSource(
				env.getRequiredProperty("spring.datasource.url"), env.getRequiredProperty("spring.datasource.username"),
				env.getRequiredProperty("spring.datasource.password")));
		TestDatabase.clear(direct);
		var http = TestAdmin.http(port).defaultStatusHandler(HttpStatusCode::isError, (request, response) -> {
		}).build();
		http.post().uri("/api/monitors").contentType(MediaType.APPLICATION_JSON)
			.body(Map.of("name", "Checkout", "url", stub.baseUrl() + "/", "intervalSeconds", 10, "timeoutMs", 1_000))
			.retrieve().toBodilessEntity();
		await().atMost(Duration.ofSeconds(15)).until(() -> page(http, "/").contains("All systems operational"));

		database.cut();

		assertThat(http.get().uri("/api/monitors").retrieve().toBodilessEntity().getStatusCode())
			.as("the API is honest about the outage")
			.isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
		assertThat(page(http, "/")).as("last known status, not an error").contains("Checkout");
		assertThat(page(http, "/actuator/health/liveness")).as("a restart would not help").contains("UP");
		assertThat(page(http, "/actuator/health/readiness")).as("keep routing: the page still works").contains("UP");

		// Make the monitor due, so recovery is visible without waiting for its interval.
		direct.sql("UPDATE probe_target SET next_probe_at = now()").update();
		int before = checks(direct);
		database.restore();

		await().atMost(Duration.ofSeconds(20)).until(() -> checks(direct) > before);
		await().atMost(Duration.ofSeconds(10))
			.until(() -> http.get().uri("/api/monitors").retrieve().toEntity(List.class).getStatusCode()
				.is2xxSuccessful());
	}

	private static String page(RestClient http, String path) {
		var response = http.get().uri(path).retrieve().toEntity(String.class);
		assertThat(response.getStatusCode()).as(path).isEqualTo(HttpStatus.OK);
		return response.getBody();
	}

	private static int checks(JdbcClient jdbc) {
		return jdbc.sql("SELECT count(*) FROM check_result").query(Integer.class).single();
	}

}
