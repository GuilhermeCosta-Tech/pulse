package dev.guilhermecosta.pulse.statuspage.internal;

import java.util.concurrent.TimeUnit;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.servlet.http.HttpServletResponse;

@Controller
class StatusPageController {

	private final StatusService status;
	private final StatusPageProperties config;

	StatusPageController(StatusService status, StatusPageProperties config) {
		this.status = status;
		this.config = config;
	}

	@GetMapping("/")
	String page(Model model, HttpServletResponse response) {
		cacheable(response);
		model.addAttribute("status", status.snapshot());
		return "status";
	}

	/** Just the dynamic part of the page; fetched periodically by {@code /js/status.js}. */
	@GetMapping("/status/fragment")
	String fragment(Model model, HttpServletResponse response) {
		cacheable(response);
		model.addAttribute("status", status.snapshot());
		return "status :: content";
	}

	@GetMapping("/api/status")
	@ResponseBody
	ResponseEntity<StatusSnapshot> api() {
		return ResponseEntity.ok().cacheControl(cacheControl()).body(status.snapshot());
	}

	private void cacheable(HttpServletResponse response) {
		response.setHeader("Cache-Control", cacheControl().getHeaderValue());
	}

	/** Lets browsers and CDNs absorb traffic for as long as the server-side snapshot is reused. */
	private CacheControl cacheControl() {
		return CacheControl.maxAge(Math.max(0, config.cacheTtl().toSeconds()), TimeUnit.SECONDS).cachePublic();
	}

}
