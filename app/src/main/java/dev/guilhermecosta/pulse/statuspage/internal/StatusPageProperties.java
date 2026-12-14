package dev.guilhermecosta.pulse.statuspage.internal;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * @param title       page title
 * @param sloTarget   availability objective per monitor over {@code historyDays}, e.g. 0.999
 * @param historyDays window for long-term availability, error budget and daily bars
 * @param cacheTtl    how long a computed snapshot is reused; protects the database from page traffic
 */
@Validated
@ConfigurationProperties("pulse.statuspage")
record StatusPageProperties(
		@NotBlank String title,
		@DecimalMin("0.5") @DecimalMax("0.99999") double sloTarget,
		@Min(1) @Max(90) int historyDays,
		@NotNull Duration cacheTtl) {
}
