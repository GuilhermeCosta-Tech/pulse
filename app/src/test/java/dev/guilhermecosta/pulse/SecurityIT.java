package dev.guilhermecosta.pulse;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

/** What is public, what is not, and why a malicious website cannot act on the administrator's behalf. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "pulse.probing.enabled=false")
@Import({ TestcontainersConfiguration.class, TestAdmin.class })
class SecurityIT {

	@Value("${local.server.port}")
	int port;

	RestClient anonymous;

	RestClient admin;

	@BeforeEach
	void setUp() {
		anonymous = tolerant(RestClient.builder().baseUrl("http://localhost:" + port));
		admin = tolerant(TestAdmin.http(port));
	}

	@ParameterizedTest
	@ValueSource(strings = { "/", "/status/fragment", "/api/status", "/css/status.css", "/js/status.js",
			"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness" })
	void statusPageAndHealthArePublic(String path) {
		assertThat(get(anonymous, path).getStatusCode()).isEqualTo(HttpStatus.OK);
	}

	@ParameterizedTest
	@ValueSource(strings = { "/api/monitors", "/api/incidents", "/admin", "/actuator", "/actuator/metrics",
			"/actuator/prometheus", "/actuator/modulith" })
	void everythingElseNeedsTheAdministrator(String path) {
		assertThat(get(anonymous, path).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(get(admin, path).getStatusCode()).isEqualTo(HttpStatus.OK);
	}

	@Test
	void wrongPasswordIsRejected() {
		var response = anonymous.get().uri("/api/monitors").headers(h -> h.setBasicAuth(TestAdmin.USERNAME, "wrong"))
			.retrieve().toEntity(String.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void unauthenticatedWritesAreRejected() {
		var response = anonymous.post().uri("/api/monitors").contentType(MediaType.APPLICATION_JSON)
			.body("{\"name\": \"x\", \"url\": \"https://example.com\"}").retrieve().toEntity(String.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void crossSiteRequestsCannotUseTheBrowsersCredentials() {
		// An HTML form on another site can only send these content types, and has no CSRF token.
		var apiAsText = admin.post().uri("/api/monitors").contentType(MediaType.TEXT_PLAIN)
			.body("{\"name\": \"x\", \"url\": \"https://example.com\"}").retrieve().toEntity(String.class);
		var adminForm = admin.post().uri("/admin/monitors").contentType(MediaType.APPLICATION_FORM_URLENCODED)
			.body("name=x&url=https://example.com").retrieve().toEntity(String.class);
		// JSON needs a CORS preflight, which must not be granted.
		var preflight = anonymous.method(HttpMethod.OPTIONS).uri("/api/monitors")
			.header(HttpHeaders.ORIGIN, "https://evil.example")
			.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST").retrieve().toEntity(String.class);

		assertThat(apiAsText.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
		assertThat(adminForm.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
		assertThat(preflight.getHeaders().getAccessControlAllowOrigin()).isNull();
	}

	@Test
	void noSessionIsCreatedAndHeadersCoverErrorResponses() {
		var response = get(anonymous, "/admin");

		assertThat(response.getHeaders().getOrEmpty(HttpHeaders.SET_COOKIE)).noneMatch(c -> c.startsWith("JSESSIONID"));
		assertThat(response.getHeaders().getFirst("Content-Security-Policy"))
			.isEqualTo(SecurityConfiguration.CONTENT_SECURITY_POLICY);
		assertThat(response.getHeaders().getFirst("X-Frame-Options")).isEqualTo("DENY");
		assertThat(response.getHeaders().getFirst("Referrer-Policy")).isEqualTo("no-referrer");
	}

	@Test
	void prometheusExposesTheMetricsUsedByTheDashboardAndAlerts() {
		get(anonymous, "/");
		// A gauge that fails to read the database reports NaN instead of failing the scrape.
		assertThat(get(admin, "/actuator/prometheus").getBody()).contains("pulse_outbox_oldest_age_seconds{")
			.contains("pulse_outbox_pending{")
			.contains("pulse_incidents_open{")
			.containsPattern("http_server_requests_seconds_bucket\\{[^}]*le=\"0.25\"")
			.doesNotContainPattern("pulse_\\S+ NaN");
	}

	private static ResponseEntity<String> get(RestClient http, String path) {
		return http.get().uri(path).retrieve().toEntity(String.class);
	}

	private static RestClient tolerant(RestClient.Builder builder) {
		return builder.defaultStatusHandler(HttpStatusCode::isError, (request, response) -> {
			// Let tests assert on error responses instead of throwing.
		}).build();
	}

}
