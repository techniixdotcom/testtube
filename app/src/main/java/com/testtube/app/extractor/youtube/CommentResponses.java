package com.testtube.app.extractor.youtube;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.grack.nanojson.JsonObject;

public final class CommentResponses {
	private CommentResponses() {
	}

	public record Posted(boolean confirmed, @Nullable String status, @NonNull String author) {
	}

	@Nullable
	public static String refusal(@NonNull JsonObject response) {
		if (!response.has("error")) return null;
		return response.getObject("error").getString("message", "no reason given");
	}

	public static boolean actionFailed(@NonNull JsonObject response) {
		for (Object result : response.getArray("actionResults")) {
			if (result instanceof JsonObject object && "STATUS_FAILED".equals(object.getString("status"))) return true;
		}
		return false;
	}

	@NonNull
	public static Posted posted(@NonNull JsonObject response, @NonNull String actionKey) {
		String status = response.getObject("actionResult").getString("status");
		JsonObject entity = YtJson.find(response, "commentEntityPayload");
		boolean confirmed = "STATUS_SUCCEEDED".equals(status) || entity != null
						|| YtJson.find(response, actionKey) != null;
		return new Posted(confirmed, status, author(response, entity));
	}

	@NonNull
	private static String author(@NonNull JsonObject response, @Nullable JsonObject entity) {
		if (entity != null) {
			String name = entity.getObject("author").getString("displayName");
			if (name != null && !name.isBlank()) return name;
		}
		JsonObject renderer = YtJson.find(response, "commentRenderer");
		if (renderer != null) {
			String name = YtJson.text(renderer.getObject("authorText"));
			if (name != null && !name.isBlank()) return name;
		}
		return "";
	}
}
