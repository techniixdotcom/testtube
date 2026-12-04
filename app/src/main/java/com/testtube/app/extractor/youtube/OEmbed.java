package com.testtube.app.extractor.youtube;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonParserException;

/** youtube.com/oembed: a video's title and channel exactly as the creator wrote them, never translated. */
public final class OEmbed {
	private OEmbed() {
	}

	/** @param author null if YouTube left it out */
	public record Names(@NonNull String title, @Nullable String author) {
	}

	/** Null if there's no title (embedding off and similar). */
	@Nullable
	public static Names parse(@NonNull String body) throws JsonParserException {
		JsonObject json = JsonParser.object().from(body);
		String title = json.getString("title");
		if (title == null || title.isBlank()) return null;
		String author = json.getString("author_name");
		return new Names(title, author == null || author.isBlank() ? null : author);
	}
}
