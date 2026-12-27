package dev.guilhermecosta.pulse;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

import jakarta.servlet.DispatcherType;

/**
 * Deny by default: only the status page, its assets and the health probes are public. Everything
 * else (API, admin pages, metrics) needs the administrator's credentials.
 *
 * <p>Authentication is stateless HTTP Basic: no server-side session, so any replica can serve any
 * request and a rollout logs nobody out (see ADR-0009).
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

	private static final Logger log = LoggerFactory.getLogger(SecurityConfiguration.class);

	/**
	 * Only same-origin resources and no inline scripts or styles, which is why the pages have no
	 * third-party assets and no inline code.
	 */
	static final String CONTENT_SECURITY_POLICY = "default-src 'self'; script-src 'self'; style-src 'self'; "
			+ "img-src 'self' data:; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'";

	private static final String[] PUBLIC_PATHS = { "/", "/status/fragment", "/api/status", "/css/**", "/js/**",
			"/favicon.ico", "/actuator/health", "/actuator/health/**" };

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
		return http
			.authorizeHttpRequests(requests -> requests
				.dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.FORWARD).permitAll()
				.requestMatchers(PUBLIC_PATHS).permitAll()
				.anyRequest().authenticated())
			.httpBasic(Customizer.withDefaults())
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			// Browsers attach Basic credentials to cross-site requests too, so the admin forms need CSRF
			// tokens (kept in a cookie, not a session). The JSON API does not: a cross-site page can only
			// send JSON, PUT or DELETE after a CORS preflight, and Pulse never allows any origin.
			.csrf(csrf -> csrf.csrfTokenRepository(csrfTokens()).ignoringRequestMatchers("/api/**"))
			.headers(headers -> headers
				.contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY))
				.referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER)))
			.build();
	}

	private static CookieCsrfTokenRepository csrfTokens() {
		var repository = new CookieCsrfTokenRepository();
		repository.setCookieCustomizer(cookie -> cookie.sameSite("Strict"));
		return repository;
	}

	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	@Bean
	UserDetailsService adminAccount(AdminProperties admin, PasswordEncoder encoder) {
		var password = admin.password();
		if (!admin.hasPassword()) {
			password = UUID.randomUUID().toString();
			log.warn("PULSE_ADMIN_PASSWORD is not set. Generated for this run only: username={} password={}",
					admin.username(), password);
		}
		return new InMemoryUserDetailsManager(
				User.withUsername(admin.username()).password(encoder.encode(password)).roles("ADMIN").build());
	}

}
