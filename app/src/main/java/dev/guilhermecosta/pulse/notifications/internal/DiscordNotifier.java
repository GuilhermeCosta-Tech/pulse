package dev.guilhermecosta.pulse.notifications.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;
import org.springframework.web.client.RestClientException;

/**
 * Sends alerts to a Discord channel through an incoming webhook.
 *
 * <p>The webhook URL itself is the credential, so no failure message ever includes it.
 */
class DiscordNotifier implements Notifier {

	/** Message flag: do not fetch the (user-supplied) monitored URL to build a preview. */
	private static final int SUPPRESS_EMBEDS = 1 << 2;

	/** Discord rejects messages over 2000 characters; every other part of an alert is short. */
	private static final int MAX_URL_LENGTH = 1_000;

	private static final ParameterizedTypeReference<Map<String, Object>> JSON_OBJECT = new ParameterizedTypeReference<>() {
	};

	private final RestClient rest;
	private final URI webhookUrl;

	DiscordNotifier(RestClient.Builder builder, NotificationsProperties.Discord properties) {
		this.rest = builder.clone().requestFactory(NotifierHttp.requestFactory()).build();
		this.webhookUrl = URI.create(properties.webhookUrl().strip());
	}

	@Override
	public String channel() {
		return "discord";
	}

	@Override
	public void send(Alert alert) throws NotificationException {
		// "parse": [] disables mentions, so a monitor named "@everyone" cannot ping the whole server.
		var body = Map.of("content", render(alert), "flags", SUPPRESS_EMBEDS, "allowed_mentions",
				Map.of("parse", List.of()));
		Response response;
		try {
			response = rest.post()
				.uri(webhookUrl)
				.contentType(MediaType.APPLICATION_JSON)
				.body(body)
				.exchange((request, http) -> new Response(http.getStatusCode().value(), readBody(http)));
		}
		catch (RestClientException ex) {
			// Only the exception type: its message may contain the webhook URL.
			throw NotificationException
				.retryable("I/O error calling Discord: " + ex.getMostSpecificCause().getClass().getSimpleName());
		}
		handle(response);
	}

	private static Map<String, Object> readBody(ConvertibleClientHttpResponse http) {
		try {
			var parsed = http.bodyTo(JSON_OBJECT);
			return parsed != null ? parsed : Map.of();
		}
		catch (RuntimeException ex) {
			return Map.of(); // success is 204 without a body; proxies may answer with HTML
		}
	}

	private static void handle(Response response) throws NotificationException {
		if (response.status() >= 200 && response.status() < 300) {
			return;
		}
		var message = "Discord returned " + response.status()
				+ (response.body().get("message") instanceof String m ? ": " + m : "");
		if (response.status() == 429) {
			throw NotificationException.rateLimited(message, retryAfter(response.body()));
		}
		if (response.status() >= 400 && response.status() < 500) {
			throw NotificationException.permanent(message); // webhook deleted, malformed message
		}
		throw NotificationException.retryable(message);
	}

	/** Discord sends fractional seconds, e.g. {@code 0.65}; round up so the retry is never early. */
	private static Duration retryAfter(Map<String, Object> body) {
		return body.get("retry_after") instanceof Number seconds
				? Duration.ofSeconds(new BigDecimal(seconds.toString()).setScale(0, RoundingMode.CEILING).longValue())
				: null;
	}

	static String render(Alert alert) {
		return switch (alert.transition()) {
			case OPENED -> "🔴 **DOWN** · " + escape(alert.monitorName()) + "\n" + url(alert) + "\n"
					+ escape(alert.reason()) + (alert.detail() != null ? ": " + escape(alert.detail()) : "") + "\n"
					+ "Failing since <t:" + alert.startedAt().getEpochSecond() + ":f>";
			case RESOLVED -> "✅ **RECOVERED** · " + escape(alert.monitorName()) + "\n" + url(alert) + "\n"
					+ "Down for " + alert.downtimeText();
		};
	}

	/** As inline code: not clickable, but never interpreted as Markdown. */
	private static String url(Alert alert) {
		var url = alert.url().replace("`", "");
		return "`" + (url.length() > MAX_URL_LENGTH ? url.substring(0, MAX_URL_LENGTH) + "…" : url) + "`";
	}

	/** User-controlled text must not become Markdown, a link or a mention. */
	static String escape(String text) {
		return text.replaceAll("([\\\\*_~`|<>\\[\\]()#@:-])", "\\\\$1");
	}

	private record Response(int status, Map<String, Object> body) {
	}

}
