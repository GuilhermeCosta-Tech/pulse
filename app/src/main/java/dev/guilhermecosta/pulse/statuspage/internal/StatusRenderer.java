package dev.guilhermecosta.pulse.statuspage.internal;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

import dev.guilhermecosta.pulse.statuspage.internal.RenderedStatus.Body;
import tools.jackson.databind.json.JsonMapper;

/** Renders a snapshot as HTML page, HTML fragment and JSON. */
@Component
class StatusRenderer {

	private final ITemplateEngine templates;
	private final JsonMapper json;

	StatusRenderer(ITemplateEngine templates, JsonMapper json) {
		this.templates = templates;
		this.json = json;
	}

	RenderedStatus render(StatusSnapshot snapshot) {
		var context = new Context(Locale.ROOT, Map.of("status", snapshot));
		return new RenderedStatus(html(templates.process("status", context)),
				html(templates.process("status", Set.of("content"), context)),
				Body.of(json.writeValueAsBytes(snapshot)));
	}

	private static Body html(String markup) {
		return Body.of(markup.getBytes(StandardCharsets.UTF_8));
	}

}
