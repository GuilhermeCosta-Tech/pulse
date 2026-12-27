package dev.guilhermecosta.pulse.notifications.internal;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.http.client.JdkClientHttpRequestFactory;

/** HTTP settings shared by the chat channels. */
final class NotifierHttp {

	private NotifierHttp() {
	}

	/**
	 * HTTP/1.1: a handful of small requests gain nothing from HTTP/2, and cleartext h2c upgrades of
	 * POSTs with a body get their stream reset by some servers/proxies. Both timeouts together stay
	 * well below the delivery lease, so a slow call is never taken over by another worker.
	 */
	static JdkClientHttpRequestFactory requestFactory() {
		var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
			.version(HttpClient.Version.HTTP_1_1)
			.connectTimeout(Duration.ofSeconds(5))
			.build());
		factory.setReadTimeout(Duration.ofSeconds(10));
		return factory;
	}

}
