package com.testtube.app.extractor.youtube;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.grack.nanojson.JsonObject;

/**
 * Answers to comment/perform_comment_action (like, unlike), comment/create_comment and
 * comment/create_comment_reply.
 */
public final class CommentResponses {
	private CommentResponses() {
	}

	/** What YouTube said about a new comment or reply. */
	public record Posted(boolean confirmed, @Nullable String status, @NonNull String author) {
	}

	/** YouTube's reason when it refused the request outright ({@code "error"}), else null. */
	@Nullable
	public static String refusal(@NonNull JsonObject response) {
		if (!response.has("error")) return null;
		return response.getObject("error").getString("message", "no reason given");
	}

	/** A like or unlike that YouTube reports as failed. */
	public static boolean actionFailed(@NonNull JsonObject response) {
		for (Object result : response.getArray("actionResults")) {
			if (result instanceof JsonObject object && "STATUS_FAILED".equals(object.getString("status"))) return true;
		}
		return false;
	}

	/**
	 * A new comment or reply. Confirmed by {@code actionResult.status}, or by YouTube sending the
	 * created comment back ({@code actionKey} or a comment entity) when the status is missing.
	 * @param actionKey createCommentAction or createCommentReplyAction
	 */
	@NonNull
	public static Posted posted(@NonNull JsonObject response, @NonNull String actionKey) {
		String status = response.getObject("actionResult").getString("status");
		JsonObject entity = YtJson.find(response, "commentEntityPayload");
		boolean confirmed = "STATUS_SUCCEEDED".equals(status) || entity != null
						|| YtJson.find(response, actionKey) != null;
		return new Posted(confirmed, status, author(response, entity));
	}

	/** Name YouTube shows on the new comment (the signed-in channel), empty if it didn't say. */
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
