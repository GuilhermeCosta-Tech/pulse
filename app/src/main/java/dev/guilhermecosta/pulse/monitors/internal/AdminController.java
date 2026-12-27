package dev.guilhermecosta.pulse.monitors.internal;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import dev.guilhermecosta.pulse.monitors.ProbeMethod;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

/**
 * Server-rendered admin pages for managing monitors. Shares validation ({@link MonitorRequest}) and
 * use cases ({@link MonitorService}) with the JSON API, so both behave the same.
 */
@Controller
@RequestMapping("/admin")
class AdminController {

	private static final MonitorRequest NEW_MONITOR = new MonitorRequest("", "https://",
			MonitorRequest.DEFAULT_METHOD, MonitorRequest.DEFAULT_EXPECTED_STATUS,
			MonitorRequest.DEFAULT_INTERVAL_SECONDS, MonitorRequest.DEFAULT_TIMEOUT_MS, true, null);

	private final MonitorService service;

	AdminController(MonitorService service) {
		this.service = service;
	}

	@ModelAttribute("methods")
	ProbeMethod[] methods() {
		return ProbeMethod.values();
	}

	@GetMapping
	String list(Model model) {
		return listPage(model, NEW_MONITOR, List.of());
	}

	@PostMapping("/monitors")
	String create(@Valid @ModelAttribute("monitor") MonitorRequest request, BindingResult result, Model model,
			HttpServletResponse response) {
		if (result.hasErrors()) {
			response.setStatus(HttpStatus.BAD_REQUEST.value());
			return listPage(model, request, messages(result));
		}
		service.create(request.toSpec());
		return "redirect:/admin";
	}

	@GetMapping("/monitors/{id}")
	String edit(@PathVariable UUID id, Model model) {
		return editPage(model, id, toRequest(service.get(id)), List.of());
	}

	@PostMapping("/monitors/{id}")
	String update(@PathVariable UUID id, @Valid @ModelAttribute("monitor") MonitorRequest request,
			BindingResult result, Model model, HttpServletResponse response) {
		if (result.hasErrors() || request.version() == null) {
			response.setStatus(HttpStatus.BAD_REQUEST.value());
			return editPage(model, id, request, messages(result));
		}
		try {
			service.update(id, request.toSpec(), request.version());
		}
		catch (OptimisticLockingFailureException ex) {
			response.setStatus(HttpStatus.CONFLICT.value());
			return editPage(model, id, toRequest(service.get(id)),
					List.of("Someone else changed this monitor. The current values are shown below."));
		}
		return "redirect:/admin";
	}

	@PostMapping("/monitors/{id}/delete")
	String delete(@PathVariable UUID id) {
		service.delete(id);
		return "redirect:/admin";
	}

	@ExceptionHandler
	void onNotFound(MonitorNotFoundException ex, HttpServletResponse response) throws IOException {
		response.sendError(HttpStatus.NOT_FOUND.value(), ex.getMessage());
	}

	private String listPage(Model model, MonitorRequest form, List<String> errors) {
		model.addAttribute("monitors", service.list());
		model.addAttribute("form", form != null ? form : NEW_MONITOR);
		model.addAttribute("action", "/admin/monitors");
		model.addAttribute("errors", errors);
		return "admin";
	}

	private String editPage(Model model, UUID id, MonitorRequest form, List<String> errors) {
		model.addAttribute("form", form != null ? form : toRequest(service.get(id)));
		model.addAttribute("action", "/admin/monitors/" + id);
		model.addAttribute("errors", errors);
		return "admin-monitor";
	}

	private static MonitorRequest toRequest(Monitor m) {
		return new MonitorRequest(m.name(), m.url(), m.method(), m.expectedStatus(), m.intervalSeconds(),
				m.timeoutMs(), m.enabled(), m.version());
	}

	private static List<String> messages(BindingResult result) {
		return result.getFieldErrors().stream().map(AdminController::message).sorted().toList();
	}

	private static String message(FieldError error) {
		return switch (error.getField()) {
			// Cross-field rules are reported on synthetic properties; their messages stand on their own.
			case "timeoutShorterThanInterval" -> error.getDefaultMessage();
			case "urlValid" -> "url: " + error.getDefaultMessage();
			default -> error.getField() + ": "
					+ (error.isBindingFailure() ? "is not a valid value" : error.getDefaultMessage());
		};
	}

}
