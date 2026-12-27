package dev.guilhermecosta.pulse.notifications.internal;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
class NotificationsConfiguration {

	private static final Logger log = LoggerFactory.getLogger(NotificationsConfiguration.class);

	/** Every configured channel, or the log when there is none, so alerts are never silently dropped. */
	@Bean
	List<Notifier> notifiers(NotificationsProperties properties) {
		var notifiers = new ArrayList<Notifier>();
		if (properties.telegram().isConfigured()) {
			notifiers.add(new TelegramNotifier(RestClient.builder(), properties.telegram()));
		}
		if (properties.discord().isConfigured()) {
			notifiers.add(new DiscordNotifier(RestClient.builder(), properties.discord()));
		}
		if (notifiers.isEmpty()) {
			log.info("No notification channel configured; alerts will be logged");
			return List.of(new LoggingNotifier());
		}
		log.info("Notifications enabled: {}", notifiers.stream().map(Notifier::channel).toList());
		return List.copyOf(notifiers);
	}

}
