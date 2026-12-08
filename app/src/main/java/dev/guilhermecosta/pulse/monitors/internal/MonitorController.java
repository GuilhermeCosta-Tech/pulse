package dev.guilhermecosta.pulse.monitors.internal;

import java.net.URI;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/monitors")
class MonitorController {

	private final MonitorService service;

	MonitorController(MonitorService service) {
		this.service = service;
	}

	@PostMapping
	ResponseEntity<MonitorResponse> create(@Valid @RequestBody MonitorRequest request) {
		var created = MonitorResponse.from(service.create(request.toSpec()));
		return ResponseEntity.created(URI.create("/api/monitors/" + created.id())).body(created);
	}

	@GetMapping
	List<MonitorResponse> list() {
		return service.list().stream().map(MonitorResponse::from).toList();
	}

	@GetMapping("/{id}")
	MonitorResponse get(@PathVariable UUID id) {
		return MonitorResponse.from(service.get(id));
	}

	@PutMapping("/{id}")
	ResponseEntity<?> update(@PathVariable UUID id, @Valid @RequestBody MonitorRequest request) {
		if (request.version() == null) {
			var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
					"'version' is required when updating a monitor");
			return ResponseEntity.of(problem).build();
		}
		return ResponseEntity.ok(MonitorResponse.from(service.update(id, request.toSpec(), request.version())));
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable UUID id) {
		service.delete(id);
	}

	/** Lists every invalid field so API clients can fix all problems in one round trip. */
	@ExceptionHandler
	ProblemDetail onInvalidRequest(MethodArgumentNotValidException ex) {
		var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid monitor");
		var errors = new TreeMap<String, String>();
		ex.getBindingResult().getFieldErrors()
			.forEach(error -> errors.merge(error.getField(), error.getDefaultMessage(), (a, b) -> a + "; " + b));
		problem.setProperty("errors", errors);
		return problem;
	}

	@ExceptionHandler
	ProblemDetail onNotFound(MonitorNotFoundException ex) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
	}

	@ExceptionHandler
	ProblemDetail onConcurrentModification(OptimisticLockingFailureException ex) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"The monitor was modified concurrently; reload it and retry with the current version");
	}

}
