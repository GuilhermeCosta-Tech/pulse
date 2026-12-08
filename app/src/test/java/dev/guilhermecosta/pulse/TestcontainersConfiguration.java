package dev.guilhermecosta.pulse;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One PostgreSQL container for the whole test JVM, shared by every Spring context.
 *
 * <p>The container is deliberately <em>not</em> a Spring bean: bean containers are stopped when
 * their context closes, which would pull the database out from under other cached contexts (for
 * example after a {@code @DirtiesContext} class). Testcontainers' Ryuk removes it when the JVM exits.
 * Tests that need a clean slate truncate their own tables.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
			DockerImageName.parse("postgres:18-alpine"));

	static {
		POSTGRES.start();
	}

	@Bean
	DynamicPropertyRegistrar postgresProperties() {
		return registry -> {
			registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
			registry.add("spring.datasource.username", POSTGRES::getUsername);
			registry.add("spring.datasource.password", POSTGRES::getPassword);
		};
	}

}
