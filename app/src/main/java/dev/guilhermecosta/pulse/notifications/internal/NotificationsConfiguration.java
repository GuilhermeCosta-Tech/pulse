package dev.guilhermecosta.pulse.notifications.internal;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
class NotificationsConfiguration {

	private static final Logger log = LoggerFactory.getLogger(NotificationsConfiguration.class);

	/** Active channels: Telegram when configured, otherwise the log, so alerts are never silently dropped. */
	@Bean
	List<Notifier> notifiers(NotificationsProperties properties) {
		if (properties.telegram().isConfigured()) {
			log.info("Notifications enabled: telegram");
			return List.of(new TelegramNotifier(RestClient.builder(), properties.telegram()));
		}
		log.info("No notification channel configured; alerts will be logged");
		return List.of(new LoggingNotifier());
	}

}
