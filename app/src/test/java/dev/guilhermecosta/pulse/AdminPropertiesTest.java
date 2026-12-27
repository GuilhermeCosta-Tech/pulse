package dev.guilhermecosta.pulse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class AdminPropertiesTest {

	@Test
	void rejectsShortPasswordsWithoutRevealingThem() {
		assertThatIllegalArgumentException().isThrownBy(() -> new AdminProperties("admin", "hunter2"))
			.withMessageContaining("at least 12")
			.withMessageNotContaining("hunter2");
	}

	@Test
	void neverPrintsThePassword() {
		var password = UUID.randomUUID().toString();

		assertThat(new AdminProperties("admin", password).toString()).doesNotContain(password).contains("******");
		assertThat(new AdminProperties("admin", "").hasPassword()).isFalse();
	}

}
