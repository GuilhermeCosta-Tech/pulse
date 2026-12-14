package dev.guilhermecosta.pulse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.AsyncConfigurer;

/** Keeps logs honest: expected listener retries are warnings, real failures stay errors. */
@Configuration(proxyBeanMethods = false)
class AsyncConfiguration implements AsyncConfigurer {

	private static final Logger log = LoggerFactory.getLogger(AsyncConfiguration.class);

	@Override
	public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
		return (ex, method, params) -> {
			if (ex instanceof RetryableListenerFailure) {
				log.warn("{} will be retried: {}", method.getDeclaringClass().getSimpleName(), ex.getMessage());
			}
			else {
				log.error("Unexpected exception in async method {}", method, ex);
			}
		};
	}

}
