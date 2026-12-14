package dev.guilhermecosta.pulse.probing.internal;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.guilhermecosta.pulse.probing.internal.ProbeResult.FailureReason;
import dev.guilhermecosta.pulse.probing.internal.ProbeResult.Outcome;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@RestController
class CheckResultController {

	private final CheckResultRepository results;

	CheckResultController(CheckResultRepository results) {
		this.results = results;
	}

	@GetMapping("/api/monitors/{monitorId}/checks")
	List<CheckResponse> recent(@PathVariable UUID monitorId,
			@RequestParam(defaultValue = "50") @Min(1) @Max(500) int limit) {
		return results.findRecent(monitorId, limit).stream().map(CheckResponse::from).toList();
	}

	record CheckResponse(Instant checkedAt, Outcome outcome, FailureReason failureReason, Integer statusCode,
			int latencyMs, String errorDetail) {

		static CheckResponse from(ProbeResult r) {
			return new CheckResponse(r.checkedAt(), r.outcome(), r.failureReason(), r.statusCode(), r.latencyMs(),
					r.errorDetail());
		}

	}

}
