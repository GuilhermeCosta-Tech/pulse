package dev.guilhermecosta.pulse.monitors.internal;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonIgnore;

import dev.guilhermecosta.pulse.monitors.ProbeMethod;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for creating or replacing a monitor. Optional fields fall back to sensible defaults.
 *
 * @param version required on update (optimistic locking); ignored on create
 */
record MonitorRequest(
		@NotBlank @Size(max = 100) String name,
		@NotBlank @Size(max = 2048) String url,
		ProbeMethod method,
		@Min(100) @Max(599) Integer expectedStatus,
		@Min(10) @Max(86_400) Integer intervalSeconds,
		@Min(100) @Max(30_000) Integer timeoutMs,
		Boolean enabled,
		Long version) {

	static final ProbeMethod DEFAULT_METHOD = ProbeMethod.GET;
	static final int DEFAULT_EXPECTED_STATUS = 200;
	static final int DEFAULT_INTERVAL_SECONDS = 60;
	static final int DEFAULT_TIMEOUT_MS = 5_000;

	MonitorSpec toSpec() {
		return new MonitorSpec(name.strip(), url.strip(), method != null ? method : DEFAULT_METHOD,
				expectedStatus != null ? expectedStatus : DEFAULT_EXPECTED_STATUS, effectiveIntervalSeconds(),
				effectiveTimeoutMs(), enabled == null || enabled);
	}

	/**
	 * Only absolute http(s) URLs with a host are accepted. URLs carrying credentials in their
	 * user-info component are rejected so secrets never get stored or logged.
	 */
	@JsonIgnore
	@AssertTrue(message = "must be an absolute http(s) URL with a host and without credentials")
	boolean isUrlValid() {
		if (url == null || url.isBlank()) {
			return true; // reported by @NotBlank
		}
		try {
			var uri = new URI(url.strip());
			var scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
			return (scheme.equals("http") || scheme.equals("https")) && uri.getHost() != null
					&& uri.getRawUserInfo() == null;
		}
		catch (URISyntaxException ex) {
			return false;
		}
	}

	@JsonIgnore
	@AssertTrue(message = "timeoutMs must be shorter than intervalSeconds")
	boolean isTimeoutShorterThanInterval() {
		return effectiveTimeoutMs() < effectiveIntervalSeconds() * 1_000L;
	}

	private int effectiveIntervalSeconds() {
		return intervalSeconds != null ? intervalSeconds : DEFAULT_INTERVAL_SECONDS;
	}

	private int effectiveTimeoutMs() {
		return timeoutMs != null ? timeoutMs : DEFAULT_TIMEOUT_MS;
	}

}
