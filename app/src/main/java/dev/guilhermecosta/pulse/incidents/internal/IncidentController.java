package dev.guilhermecosta.pulse.incidents.internal;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.guilhermecosta.pulse.incidents.internal.Incident.Resolution;
import dev.guilhermecosta.pulse.probing.FailureReason;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@RestController
class IncidentController {

	private final IncidentRepository incidents;

	IncidentController(IncidentRepository incidents) {
		this.incidents = incidents;
	}

	/** Most recently opened first; filter by {@code open=true} and/or {@code monitorId}. */
	@GetMapping("/api/incidents")
	List<IncidentResponse> list(@RequestParam(defaultValue = "false") boolean open,
			@RequestParam(required = false) UUID monitorId,
			@RequestParam(defaultValue = "50") @Min(1) @Max(500) int limit) {
		return incidents.findRecent(open, monitorId, limit).stream().map(IncidentResponse::from).toList();
	}

	record IncidentResponse(UUID id, UUID monitorId, String monitorName, String url, String status, Instant startedAt,
			Instant openedAt, Instant resolvedAt, Resolution resolution, FailureReason failureReason,
			String failureDetail) {

		static IncidentResponse from(Incident i) {
			return new IncidentResponse(i.id(), i.monitorId(), i.monitorName(), i.url(),
					i.isOpen() ? "OPEN" : "RESOLVED", i.startedAt(), i.openedAt(), i.resolvedAt(), i.resolution(),
					i.failureReason(), i.failureDetail());
		}

	}

}
