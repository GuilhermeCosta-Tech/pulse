package dev.guilhermecosta.pulse.probing.internal;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLException;

import org.springframework.stereotype.Component;

import dev.guilhermecosta.pulse.probing.internal.ProbeResult.FailureReason;

/**
 * Executes a single HTTP probe. Blocking by design: callers run it on a virtual thread, so blocking
 * I/O is cheap and the code stays straightforward.
 */
@Component
class HttpProber {

	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

	private final HttpClient client;
	private final TargetAddressPolicy addressPolicy;
	private final Clock clock;
	private final String userAgent;

	HttpProber(TargetAddressPolicy addressPolicy, ProbingProperties properties, Clock clock) {
		this.addressPolicy = addressPolicy;
		this.clock = clock;
		this.userAgent = properties.userAgent();
		this.client = HttpClient.newBuilder()
			.connectTimeout(CONNECT_TIMEOUT)
			// Redirects are reported as-is: following them could bypass the address policy.
			.followRedirects(HttpClient.Redirect.NEVER)
			.build();
	}

	ProbeResult probe(ProbeTarget target) {
		var checkedAt = clock.instant();
		long start = System.nanoTime();
		try {
			var uri = URI.create(target.url());
			var blockedReason = addressPolicy.check(uri.getHost());
			if (blockedReason != null) {
				return ProbeResult.down(checkedAt, FailureReason.BLOCKED_TARGET, null, elapsedMs(start), blockedReason);
			}
			var request = HttpRequest.newBuilder(uri)
				.method(target.method().name(), HttpRequest.BodyPublishers.noBody())
				.timeout(Duration.ofMillis(target.timeoutMs()))
				.header("User-Agent", userAgent)
				.build();
			// Only the status matters; the body is discarded without being buffered.
			var response = client.send(request, HttpResponse.BodyHandlers.discarding());
			int latency = elapsedMs(start);
			if (response.statusCode() == target.expectedStatus()) {
				return ProbeResult.up(checkedAt, response.statusCode(), latency);
			}
			return ProbeResult.down(checkedAt, FailureReason.UNEXPECTED_STATUS, response.statusCode(), latency,
					"expected " + target.expectedStatus() + " but got " + response.statusCode());
		}
		catch (HttpTimeoutException ex) {
			return ProbeResult.down(checkedAt, FailureReason.TIMEOUT, null, elapsedMs(start),
					"no response within " + target.timeoutMs() + " ms");
		}
		catch (UnknownHostException ex) {
			return ProbeResult.down(checkedAt, FailureReason.CONNECTION_ERROR, null, elapsedMs(start),
					"unknown host");
		}
		catch (ConnectException ex) {
			return ProbeResult.down(checkedAt, FailureReason.CONNECTION_ERROR, null, elapsedMs(start),
					"connection refused or unreachable");
		}
		catch (SSLException ex) {
			return ProbeResult.down(checkedAt, FailureReason.CONNECTION_ERROR, null, elapsedMs(start),
					"TLS error: " + ex.getMessage());
		}
		catch (IOException | IllegalArgumentException ex) {
			return ProbeResult.down(checkedAt, FailureReason.CONNECTION_ERROR, null, elapsedMs(start),
					ex.getClass().getSimpleName() + (ex.getMessage() != null ? ": " + ex.getMessage() : ""));
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Probe interrupted", ex);
		}
	}

	private static int elapsedMs(long startNanos) {
		return (int) TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
	}

}
