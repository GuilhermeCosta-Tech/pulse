package dev.guilhermecosta.pulse.notifications.internal;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;
import org.springframework.web.client.RestClientException;

/**
 * Sends alerts through the Telegram Bot API ({@code sendMessage}).
 *
 * <p>The bot token is part of the request path, so it can appear in client exception messages.
 * Every failure is therefore converted to a {@link NotificationException} built from the HTTP
 * status and Telegram's own error description only.
 */
class TelegramNotifier implements Notifier {

	private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'")
		.withZone(ZoneOffset.UTC);

	private static final ParameterizedTypeReference<Map<String, Object>> JSON_OBJECT = new ParameterizedTypeReference<>() {
	};

	private final RestClient rest;
	private final String botToken;
	private final String chatId;

	TelegramNotifier(RestClient.Builder builder, NotificationsProperties.Telegram properties) {
		// HTTP/1.1: a handful of small requests gain nothing from HTTP/2, and cleartext h2c upgrades of
		// POSTs with a body get their stream reset by some servers/proxies.
		var requestFactory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
			.version(HttpClient.Version.HTTP_1_1)
			.connectTimeout(Duration.ofSeconds(5))
			.build());
		requestFactory.setReadTimeout(Duration.ofSeconds(10));
		this.rest = builder.clone().baseUrl(properties.apiBaseUrl().toString()).requestFactory(requestFactory).build();
		this.botToken = properties.botToken();
		this.chatId = properties.chatId();
	}

	@Override
	public String channel() {
		return "telegram";
	}

	@Override
	public void send(Alert alert) throws NotificationException {
		var body = Map.of("chat_id", chatId, "text", render(alert), "parse_mode", "HTML",
				// Telegram would otherwise fetch the (user-supplied) monitored URL to build a preview.
				"link_preview_options", Map.of("is_disabled", true));
		Response response;
		try {
			response = rest.post()
				.uri("/bot{token}/sendMessage", botToken)
				.contentType(MediaType.APPLICATION_JSON)
				.body(body)
				.exchange((request, http) -> new Response(http.getStatusCode().value(), readBody(http)));
		}
		catch (RestClientException ex) {
			var cause = ex.getMostSpecificCause();
			throw NotificationException.retryable("I/O error calling Telegram: " + cause.getClass().getSimpleName()
					+ (cause.getMessage() != null ? ": " + redact(cause.getMessage()) : ""));
		}
		handle(response);
	}

	/** Error messages may embed the request URL, whose path contains the bot token. */
	private String redact(String message) {
		return message.replace(botToken, "******");
	}

	private static Map<String, Object> readBody(ConvertibleClientHttpResponse http) {
		try {
			var parsed = http.bodyTo(JSON_OBJECT);
			return parsed != null ? parsed : Map.of();
		}
		catch (RuntimeException ex) {
			return Map.of(); // e.g. an HTML error page from a proxy
		}
	}

	private static void handle(Response response) throws NotificationException {
		if (response.status() == 200 && Boolean.TRUE.equals(response.body().get("ok"))) {
			return;
		}
		var message = "Telegram returned " + response.status()
				+ (response.body().get("description") instanceof String d ? ": " + d : "");
		if (response.status() == 429) {
			throw NotificationException.rateLimited(message, retryAfter(response.body()));
		}
		if (response.status() >= 400 && response.status() < 500) {
			throw NotificationException.permanent(message); // bad token, unknown chat, malformed message
		}
		throw NotificationException.retryable(message);
	}

	private static Duration retryAfter(Map<String, Object> body) {
		if (body.get("parameters") instanceof Map<?, ?> parameters
				&& parameters.get("retry_after") instanceof Number seconds) {
			return Duration.ofSeconds(seconds.longValue());
		}
		return null;
	}

	static String render(Alert alert) {
		return switch (alert.transition()) {
			case OPENED -> "🔴 <b>DOWN</b> · " + escape(alert.monitorName()) + "\n" + escape(alert.url()) + "\n"
					+ escape(alert.reason()) + (alert.detail() != null ? ": " + escape(alert.detail()) : "") + "\n"
					+ "Failing since " + TIMESTAMP.format(alert.startedAt());
			case RESOLVED -> "✅ <b>RECOVERED</b> · " + escape(alert.monitorName()) + "\n" + escape(alert.url())
					+ "\n" + "Down for " + alert.downtimeText();
		};
	}

	/** Telegram HTML mode: user-controlled text (names, URLs, error details) must not become markup. */
	static String escape(String text) {
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	private record Response(int status, Map<String, Object> body) {
	}

}
