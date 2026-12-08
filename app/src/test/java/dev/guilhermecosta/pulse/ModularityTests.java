package dev.guilhermecosta.pulse;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.docs.Documenter;

/** Fails the build if a module reaches into another module's internals or if modules form a cycle. */
class ModularityTests {

	private final ApplicationModules modules = ApplicationModules.of(PulseApplication.class);

	@Test
	void verifiesModuleBoundaries() {
		modules.verify();
	}

	@Test
	void writesModuleDocumentation() {
		// Generates C4/PlantUML diagrams and module canvases under target/spring-modulith-docs.
		new Documenter(modules).writeDocumentation();
	}

}
