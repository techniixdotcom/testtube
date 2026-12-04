package com.testtube.app.extractor.youtube;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonParserException;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;

/** Saved responses from src/test/resources/youtube. */
final class Fixtures {
	private Fixtures() {
	}

	static String text(String name) throws IOException {
		try (InputStream in = stream(name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	static JsonObject json(String name) throws IOException, JsonParserException {
		return JsonParser.object().from(text(name));
	}

	static Reader reader(String name) {
		return new InputStreamReader(stream(name), StandardCharsets.UTF_8);
	}

	private static InputStream stream(String name) {
		InputStream in = Fixtures.class.getResourceAsStream("/youtube/" + name);
		if (in == null) throw new IllegalArgumentException("no fixture " + name);
		return in;
	}
}
