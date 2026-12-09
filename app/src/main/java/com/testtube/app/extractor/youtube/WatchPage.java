package com.testtube.app.extractor.youtube;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.grack.nanojson.JsonObject;
import com.testtube.app.Constant;

public final class WatchPage {
	private WatchPage() {
	}

	public record Summary(@NonNull String title, long views, boolean live, @Nullable String published,
	                      @Nullable String channelName, @Nullable String channelUrl, @Nullable String avatarUrl) {
	}

	@Nullable
	public static String autoplayId(@NonNull JsonObject response) {
		for (Object set : response.getObject("contents").getObject("twoColumnWatchNextResults")
						.getObject("autoplay").getObject("autoplay").getArray("sets")) {
			if (!(set instanceof JsonObject object)) continue;
			String id = object.getObject("autoplayVideo").getObject("watchEndpoint").getString("videoId");
			if (id != null && !id.isBlank()) return id;
		}
		String id = response.getObject("playerOverlays").getObject("playerOverlayRenderer").getObject("autoplay")
						.getObject("playerOverlayAutoplayRenderer").getString("videoId");
		return id == null || id.isBlank() ? null : id;
	}

	@Nullable
	public static Summary parse(@NonNull JsonObject response) {
		JsonObject primary = null;
		JsonObject secondary = null;
		for (Object part : response.getObject("contents").getObject("twoColumnWatchNextResults")
						.getObject("results").getObject("results").getArray("contents")) {
			if (!(part instanceof JsonObject object)) continue;
			if (object.has("videoPrimaryInfoRenderer")) primary = object.getObject("videoPrimaryInfoRenderer");
			if (object.has("videoSecondaryInfoRenderer")) secondary = object.getObject("videoSecondaryInfoRenderer");
		}
		if (primary == null) return null;
		String title = YtJson.text(primary.getObject("title"));
		if (title == null || title.isBlank()) return null;
		JsonObject views = primary.getObject("viewCount").getObject("videoViewCountRenderer");
		String published = YtJson.text(primary.getObject("relativeDateText"));
		if (published == null || published.isBlank()) published = YtJson.text(primary.getObject("dateText"));

		JsonObject owner = secondary != null ? secondary.getObject("owner").getObject("videoOwnerRenderer")
						: new JsonObject();
		JsonObject browse = owner.getObject("navigationEndpoint").getObject("browseEndpoint");
		String path = browse.getString("canonicalBaseUrl");
		String channelId = browse.getString("browseId");
		String channelUrl = path != null && path.startsWith("/") ? Constant.HOME_URL + path
						: channelId != null ? Constant.HOME_URL + "/channel/" + channelId : null;
		return new Summary(title, YtJson.count(YtJson.text(views.getObject("viewCount"))), views.getBoolean("isLive"),
						published == null || published.isBlank() ? null : published,
						YtJson.text(owner.getObject("title")), channelUrl,
						YtJson.largestThumbnail(owner.getObject("thumbnail")));
	}
}
