package dev.guilhermecosta.pulse.statuspage.internal;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import dev.guilhermecosta.pulse.statuspage.internal.RenderedStatus.Body;

/** Serves pre-rendered bytes, so a request costs a memory copy however many monitors there are. */
@RestController
class StatusPageController {

	private static final MediaType HTML = new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8);

	private final StatusService status;
	private final StatusPageProperties config;

	StatusPageController(StatusService status, StatusPageProperties config) {
		this.status = status;
		this.config = config;
	}

	@GetMapping("/")
	ResponseEntity<byte[]> page(@RequestHeader(name = HttpHeaders.ACCEPT_ENCODING, defaultValue = "") String encodings) {
		return respond(status.current().page(), HTML, encodings);
	}

	/** Just the dynamic part of the page; fetched periodically by {@code /js/status.js}. */
	@GetMapping("/status/fragment")
	ResponseEntity<byte[]> fragment(
			@RequestHeader(name = HttpHeaders.ACCEPT_ENCODING, defaultValue = "") String encodings) {
		return respond(status.current().fragment(), HTML, encodings);
	}

	@GetMapping("/api/status")
	ResponseEntity<byte[]> api(@RequestHeader(name = HttpHeaders.ACCEPT_ENCODING, defaultValue = "") String encodings) {
		return respond(status.current().json(), MediaType.APPLICATION_JSON, encodings);
	}

	private ResponseEntity<byte[]> respond(Body body, MediaType type, String acceptedEncodings) {
		boolean gzip = acceptedEncodings.contains("gzip") && !acceptedEncodings.contains("gzip;q=0");
		var response = ResponseEntity.ok()
			.contentType(type)
			.cacheControl(cacheControl())
			.header(HttpHeaders.VARY, HttpHeaders.ACCEPT_ENCODING);
		if (gzip) {
			response.header(HttpHeaders.CONTENT_ENCODING, "gzip");
		}
		return response.body(gzip ? body.gzip() : body.plain());
	}

	/** Lets browsers and CDNs absorb traffic for as long as the server-side snapshot is reused. */
	private CacheControl cacheControl() {
		return CacheControl.maxAge(Math.max(0, config.cacheTtl().toSeconds()), TimeUnit.SECONDS).cachePublic();
	}

}
