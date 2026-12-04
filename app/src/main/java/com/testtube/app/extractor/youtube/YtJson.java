package com.testtube.app.extractor.youtube;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;

/** Small readers shared by the YouTube response parsers. Plain Java, tested without Android. */
public final class YtJson {
	/** Deepest nesting searched; real responses stay well under it. */
	private static final int MAX_DEPTH = 32;

	private YtJson() {
	}

	/** First object stored under {@code key} anywhere below {@code node}, depth first. */
	@Nullable
	public static JsonObject find(@Nullable Object node, @NonNull String key) {
		return find(node, key, 0);
	}

	@Nullable
	private static JsonObject find(@Nullable Object node, @NonNull String key, int depth) {
		if (depth > MAX_DEPTH) return null;
		if (node instanceof JsonObject object) {
			if (object.get(key) instanceof JsonObject found) return found;
			for (Object value : object.values()) {
				JsonObject found = find(value, key, depth + 1);
				if (found != null) return found;
			}
		} else if (node instanceof JsonArray array) {
			for (Object value : array) {
				JsonObject found = find(value, key, depth + 1);
				if (found != null) return found;
			}
		}
		return null;
	}

	/**
	 * YouTube's text object as plain text: {@code {"simpleText": …}}, {@code {"runs": [{"text": …}]}}
	 * or the newer {@code {"content": …}}. Null if it has none.
	 */
	@Nullable
	public static String text(@NonNull JsonObject text) {
		String simple = text.getString("simpleText");
		if (simple != null) return simple;
		JsonArray runs = text.getArray("runs");
		if (!runs.isEmpty()) {
			StringBuilder out = new StringBuilder();
			for (Object run : runs) {
				if (run instanceof JsonObject part && part.getString("text") != null) out.append(part.getString("text"));
			}
			return out.toString();
		}
		return text.getString("content");
	}

	/** Largest picture's link from {@code {"thumbnails": [{"url": …}, …]}} (YouTube lists smallest first). */
	@Nullable
	public static String largestThumbnail(@NonNull JsonObject image) {
		JsonArray thumbnails = image.getArray("thumbnails");
		for (int i = thumbnails.size() - 1; i >= 0; i--) {
			String url = thumbnails.getObject(i).getString("url");
			if (url != null && !url.isBlank()) return url;
		}
		return null;
	}

	/** Number in YouTube's wording ("1,234,567 views", "1.234 vues"), or -1. */
	public static long count(@Nullable String text) {
		if (text == null) return -1;
		long value = 0;
		int length = 0;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c < '0' || c > '9') continue;
			// 19 digits can overflow a long
			if (++length > 18) return -1;
			value = value * 10 + (c - '0');
		}
		return length == 0 ? -1 : value;
	}
}
