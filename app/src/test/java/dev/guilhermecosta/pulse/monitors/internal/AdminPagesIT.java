package dev.guilhermecosta.pulse.monitors.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

import dev.guilhermecosta.pulse.TestAdmin;
import dev.guilhermecosta.pulse.TestDatabase;
import dev.guilhermecosta.pulse.TestcontainersConfiguration;

/** The admin pages used like a browser would: load the page, submit its form with the CSRF token. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "pulse.probing.enabled=false")
@Import({ TestcontainersConfiguration.class, TestAdmin.class })
class AdminPagesIT {

	private static final Pattern CSRF_FIELD = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"");

	@Value("${local.server.port}")
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	MonitorService monitors;

	RestClient browser;

	@BeforeEach
	void setUp() {
		TestDatabase.clear(jdbc);
		browser = TestAdmin.http(port)
			// Redirects are part of what is asserted.
			.requestFactory(new JdkClientHttpRequestFactory(
					HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()))
			.defaultStatusHandler(HttpStatusCode::isError, (request, response) -> {
			})
			.build();
	}

	@Test
	void createsEditsPausesAndDeletesAMonitor() {
		var created = submit("/admin", "/admin/monitors", form("Checkout <b>API</b>", "https://example.com/health"));

		assertThat(created.getStatusCode()).isEqualTo(HttpStatus.FOUND);
		assertThat(created.getHeaders().getLocation()).hasPath("/admin");
		assertThat(page("/admin").getBody()).contains("Checkout &lt;b&gt;API&lt;/b&gt;")
			.contains("https://example.com/health")
			.contains("Active");
		var monitor = monitors.list().getFirst();
		assertThat(monitor.enabled()).isTrue();

		var editPath = "/admin/monitors/" + monitor.id();
		assertThat(page(editPath).getBody()).contains("name=\"version\" value=\"0\"").contains("checked");
		var changes = form("Checkout", "https://example.com/health");
		changes.put("version", "0");
		changes.remove("enabled"); // an unchecked box is simply absent from the request
		assertThat(submit(editPath, editPath, changes).getStatusCode()).isEqualTo(HttpStatus.FOUND);
		assertThat(monitors.get(monitor.id())).satisfies(m -> {
			assertThat(m.name()).isEqualTo("Checkout");
			assertThat(m.enabled()).isFalse();
		});

		assertThat(submit("/admin", editPath + "/delete", Map.of()).getStatusCode()).isEqualTo(HttpStatus.FOUND);
		assertThat(monitors.list()).isEmpty();
		assertThat(page(editPath).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
	}

	@Test
	void invalidInputIsExplainedAndKept() {
		var form = form("My service", "ftp://example.com");
		form.put("intervalSeconds", "not-a-number");

		var badNumber = submit("/admin", "/admin/monitors", form);
		form.put("intervalSeconds", "60");
		var badUrl = submit("/admin", "/admin/monitors", form);

		assertThat(badNumber.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
		assertThat(badNumber.getBody()).contains("intervalSeconds: is not a valid value");
		assertThat(badUrl.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
		assertThat(badUrl.getBody()).contains("url: must be an absolute http(s) URL").contains("value=\"My service\"");
		assertThat(monitors.list()).isEmpty();
	}

	@Test
	void concurrentEditsAreReportedInsteadOfOverwritten() {
		submit("/admin", "/admin/monitors", form("Original", "https://example.com"));
		var path = "/admin/monitors/" + monitors.list().getFirst().id();
		var mine = form("Mine", "https://example.com");
		mine.put("version", "0");
		var theirs = form("Theirs", "https://example.com");
		theirs.put("version", "0");

		submit(path, path, theirs);
		var conflict = submit(path, path, mine);

		assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		assertThat(conflict.getBody()).contains("Someone else changed this monitor").contains("value=\"Theirs\"");
		assertThat(monitors.list().getFirst().name()).isEqualTo("Theirs");
	}

	private static Map<String, String> form(String name, String url) {
		return new java.util.HashMap<>(Map.of("name", name, "url", url, "method", "GET", "expectedStatus", "200",
				"intervalSeconds", "60", "timeoutMs", "5000", "_enabled", "on", "enabled", "true"));
	}

	private ResponseEntity<String> page(String path) {
		return browser.get().uri(path).retrieve().toEntity(String.class);
	}

	/** Loads {@code formPage} for its CSRF token and cookie, then posts the fields to {@code action}. */
	private ResponseEntity<String> submit(String formPage, String action, Map<String, String> fields) {
		var page = page(formPage);
		var token = CSRF_FIELD.matcher(page.getBody());
		assertThat(token.find()).as("CSRF field in %s", formPage).isTrue();
		var cookie = page.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
		assertThat(cookie).contains("SameSite=Strict").contains("HttpOnly");

		var body = new LinkedMultiValueMap<String, String>();
		fields.forEach((name, value) -> body.put(name, List.of(value)));
		body.add("_csrf", token.group(1));
		return browser.post().uri(action).contentType(MediaType.APPLICATION_FORM_URLENCODED)
			.header(HttpHeaders.COOKIE, cookie.split(";", 2)[0]).body(body).retrieve().toEntity(String.class);
	}

}
