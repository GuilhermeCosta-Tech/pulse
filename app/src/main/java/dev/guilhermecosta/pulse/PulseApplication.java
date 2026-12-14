package dev.guilhermecosta.pulse;

import java.time.Clock;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableAsync // required by @ApplicationModuleListener (async, after-commit listeners)
@EnableScheduling
public class PulseApplication {

	public static void main(String[] args) {
		SpringApplication.run(PulseApplication.class, args);
	}

	/** Injected everywhere "now" matters, so time-dependent logic stays testable. */
	@Bean
	Clock clock() {
		return Clock.systemUTC();
	}

}
