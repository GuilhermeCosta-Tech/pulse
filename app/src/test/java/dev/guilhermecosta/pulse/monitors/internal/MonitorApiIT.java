package dev.guilhermecosta.pulse.monitors.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

import dev.guilhermecosta.pulse.TestAdmin;
import dev.guilhermecosta.pulse.TestcontainersConfiguration;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "pulse.probing.enabled=false")
@Import({ TestcontainersConfiguration.class, TestAdmin.class })
class MonitorApiIT {

	private static final ParameterizedTypeReference<Map<String, Object>> JSON = new ParameterizedTypeReference<>() {
	};

	@Value("${local.server.port}")
	int port;

	RestClient http;

	@BeforeEach
	void setUp() {
		http = TestAdmin.http(port)
			.defaultStatusHandler(HttpStatusCode::isError, (request, response) -> {
				// Let tests assert on error responses instead of throwing.
			})
			.build();
	}

	@Test
	void createsMonitorWithDefaults() {
		var response = post(Map.of("name", "Example", "url", "https://example.com/health"));

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		var body = response.getBody();
		assertThat(response.getHeaders().getLocation()).hasToString("/api/monitors/" + body.get("id"));
		assertThat(body).containsEntry("method", "GET")
			.containsEntry("expectedStatus", 200)
			.containsEntry("intervalSeconds", 60)
			.containsEntry("timeoutMs", 5000)
			.containsEntry("enabled", true)
			.containsEntry("version", 0);
	}

	@Test
	void rejectsInvalidMonitors() {
		assertBadRequest(Map.of("name", "", "url", "https://example.com"));
		assertBadRequest(Map.of("name", "ftp", "url", "ftp://example.com/file"));
		assertBadRequest(Map.of("name", "relative", "url", "/health"));
		assertBadRequest(Map.of("name", "credentials", "url", urlWithRandomUserInfo()));
		assertBadRequest(Map.of("name", "too fast", "url", "https://example.com", "intervalSeconds", 5));
		assertBadRequest(Map.of("name", "timeout", "url", "https://example.com", "intervalSeconds", 10,
				"timeoutMs", 10_000));
	}

	@Test
	void reportsEveryInvalidField() {
		var response = post(Map.of("name", "", "url", "https://example.com", "intervalSeconds", 5));

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
		assertThat(response.getBody().get("errors")).asInstanceOf(InstanceOfAssertFactories.MAP)
			.containsKeys("name", "intervalSeconds");
	}

	@Test
	void updatesWithOptimisticLocking() {
		var created = post(Map.of("name", "Before", "url", "https://example.com")).getBody();
		var id = created.get("id");

		var updated = put(id, Map.of("name", "After", "url", "https://example.com", "version", 0));
		assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(updated.getBody()).containsEntry("name", "After").containsEntry("version", 1);

		// A client still holding version 0 must not overwrite the newer state.
		var stale = put(id, Map.of("name", "Lost update", "url", "https://example.com", "version", 0));
		assertThat(stale.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		assertThat(get(id).getBody()).containsEntry("name", "After");

		var missingVersion = put(id, Map.of("name", "No version", "url", "https://example.com"));
		assertThat(missingVersion.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
	}

	@Test
	void deletesMonitor() {
		var id = post(Map.of("name", "Doomed", "url", "https://example.com")).getBody().get("id");

		var deleted = http.delete().uri("/api/monitors/{id}", id).retrieve().toBodilessEntity();
		assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
		assertThat(get(id).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
	}

	@Test
	void returnsProblemDetailForUnknownMonitor() {
		var response = get("00000000-0000-0000-0000-000000000000");

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
	}

	/** Builds a URL with a user-info component from random values; no credential is hardcoded. */
	private static String urlWithRandomUserInfo() {
		try {
			var userInfo = UUID.randomUUID() + ":" + UUID.randomUUID();
			return new URI("https", userInfo, "example.com", -1, "/", null, null).toString();
		}
		catch (URISyntaxException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private void assertBadRequest(Map<String, Object> body) {
		var response = post(body);
		assertThat(response.getStatusCode()).as("POST %s", body).isEqualTo(HttpStatus.BAD_REQUEST);
	}

	private ResponseEntity<Map<String, Object>> post(Map<String, Object> body) {
		return http.post().uri("/api/monitors").contentType(MediaType.APPLICATION_JSON).body(body).retrieve()
			.toEntity(JSON);
	}

	private ResponseEntity<Map<String, Object>> put(Object id, Map<String, Object> body) {
		return http.put().uri("/api/monitors/{id}", id).contentType(MediaType.APPLICATION_JSON)
			.body(new HashMap<>(body)).retrieve().toEntity(JSON);
	}

	private ResponseEntity<Map<String, Object>> get(Object id) {
		return http.get().uri("/api/monitors/{id}", id).retrieve().toEntity(JSON);
	}

}
