package dev.guilhermecosta.pulse.incidents.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * @param failureThreshold consecutive failed probes required to open an incident; higher values
 *                         trade detection speed for fewer false alarms from transient blips
 */
@Validated
@ConfigurationProperties("pulse.incidents")
record IncidentsProperties(@Min(1) @Max(20) int failureThreshold) {
}
