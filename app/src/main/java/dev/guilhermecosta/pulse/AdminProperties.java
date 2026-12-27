package dev.guilhermecosta.pulse;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The single administrator account protecting everything except the public status page.
 *
 * @param password at least 12 characters; when empty, a random one is generated and logged at
 *                 startup, so an instance is never reachable with a well-known password
 */
@ConfigurationProperties("pulse.admin")
record AdminProperties(String username, String password) {

	static final int MIN_PASSWORD_LENGTH = 12;

	AdminProperties {
		if (username == null || username.isBlank()) {
			throw new IllegalArgumentException("pulse.admin.username must not be blank");
		}
		if (password != null && !password.isEmpty() && password.length() < MIN_PASSWORD_LENGTH) {
			throw new IllegalArgumentException(
					"pulse.admin.password must have at least " + MIN_PASSWORD_LENGTH + " characters");
		}
	}

	boolean hasPassword() {
		return password != null && !password.isEmpty();
	}

	/** Never print the password, e.g. if configuration gets logged. */
	@Override
	public String toString() {
		return "AdminProperties[username=" + username + ", password=" + (hasPassword() ? "******" : "<unset>") + "]";
	}

}
