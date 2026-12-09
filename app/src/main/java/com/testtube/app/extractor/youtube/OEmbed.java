package com.testtube.app.extractor.youtube;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonParserException;

public final class OEmbed {
	private OEmbed() {
	}

	public record Names(@NonNull String title, @Nullable String author) {
	}

	@Nullable
	public static Names parse(@NonNull String body) throws JsonParserException {
		JsonObject json = JsonParser.object().from(body);
		String title = json.getString("title");
		if (title == null || title.isBlank()) return null;
		String author = json.getString("author_name");
		return new Names(title, author == null || author.isBlank() ? null : author);
	}
}
