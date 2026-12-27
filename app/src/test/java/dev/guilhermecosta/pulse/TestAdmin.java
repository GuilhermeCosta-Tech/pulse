package dev.guilhermecosta.pulse;

import java.util.UUID;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.web.client.RestClient;

/** Import this in tests that call protected endpoints: it sets the administrator's password. */
@TestConfiguration(proxyBeanMethods = false)
public class TestAdmin {

	public static final String USERNAME = "admin";

	/** Random, runtime-generated: no credential-like literal in the repository. */
	public static final String PASSWORD = UUID.randomUUID().toString();

	@Bean
	DynamicPropertyRegistrar adminProperties() {
		return registry -> registry.add("pulse.admin.password", () -> PASSWORD);
	}

	/** An HTTP client for the application on {@code port}, authenticated as the administrator. */
	public static RestClient.Builder http(int port) {
		return RestClient.builder()
			.baseUrl("http://localhost:" + port)
			.defaultHeaders(headers -> headers.setBasicAuth(USERNAME, PASSWORD));
	}

}
