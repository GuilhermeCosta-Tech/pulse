package dev.guilhermecosta.pulse.statuspage.internal;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.zip.GZIPOutputStream;

/** A snapshot in every representation Pulse serves, ready to be copied to a response. */
record RenderedStatus(Body page, Body fragment, Body json) {

	/** One representation, plain and compressed. */
	record Body(byte[] plain, byte[] gzip) {

		static Body of(byte[] content) {
			var compressed = new ByteArrayOutputStream();
			try (var gzip = new GZIPOutputStream(compressed)) {
				gzip.write(content);
			}
			catch (IOException ex) {
				throw new UncheckedIOException(ex); // cannot happen: writes to memory
			}
			return new Body(content, compressed.toByteArray());
		}

	}

}
