package dev.guilhermecosta.pulse;

import java.io.IOException;
import java.io.UncheckedIOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;

/**
 * One PostgreSQL for the whole test JVM, shared by every Spring context.
 *
 * <p>The database is deliberately <em>not</em> a Spring bean: beans are stopped when their context
 * closes, which would pull the database out from under other cached contexts (for example after a
 * {@code @DirtiesContext} class). Testcontainers' Ryuk, or a shutdown hook for the embedded server,
 * removes it when the JVM exits. Tests that need a clean slate truncate their own tables.
 *
 * <p>With Docker (always the case in CI) this is the {@code postgres:18-alpine} container. Without
 * Docker it is a native PostgreSQL 18 started from binaries downloaded by Maven, so the tests and
 * {@link TestPulseApplication} need nothing but a JDK.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	private static final Logger log = LoggerFactory.getLogger(TestcontainersConfiguration.class);

	private static final Database DATABASE = start();

	private record Database(String url, String username, String password) {
	}

	private static Database start() {
		if (DockerClientFactory.instance().isDockerAvailable()) {
			var container = new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));
			container.start();
			return new Database(container.getJdbcUrl(), container.getUsername(), container.getPassword());
		}
		log.warn("Docker is not available: using an embedded PostgreSQL instead");
		try {
			var embedded = EmbeddedPostgres.builder().setLocaleConfig("locale", "C").start();
			return new Database(embedded.getJdbcUrl("postgres", "postgres"), "postgres", "postgres");
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Could not start the embedded PostgreSQL", ex);
		}
	}

	@Bean
	DynamicPropertyRegistrar postgresProperties() {
		return registry -> {
			registry.add("spring.datasource.url", DATABASE::url);
			registry.add("spring.datasource.username", DATABASE::username);
			registry.add("spring.datasource.password", DATABASE::password);
		};
	}

}
