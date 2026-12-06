package com.testtube.app.extractor.youtube;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The TV app's (TVHTML5) "next" response: the shelf of videos YouTube suggests for the one playing,
 * as tiles, and the token for more of that shelf. Plain Java, tested without Android.
 */
public final class TvNext {
	/**
	 * A suggested video.
	 * @param channelId       null if the tile doesn't link its channel
	 * @param durationSeconds -1 if unknown (live)
	 * @param viewsText       YouTube's wording ("81K views"), null if none or live
	 * @param published       YouTube's wording ("4 months ago"), null if none
	 */
	public record Tile(@NonNull String videoId, @NonNull String title, @Nullable String author,
	                   @Nullable String channelId, long durationSeconds, @Nullable String viewsText,
	                   @Nullable String published, boolean live) {
	}

	/** @param continuation token for more of the same shelf, null at its end */
	public record Page(@NonNull List<Tile> tiles, @Nullable String continuation) {
	}

	private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
	private static final Pattern CHANNEL_ID = Pattern.compile("UC[A-Za-z0-9_-]{22}");
	private static final String CONTENT_TYPE_VIDEO = "TILE_CONTENT_TYPE_VIDEO";
	private static final String TILE_STYLE_SHORTS = "TILE_STYLE_YTLR_SHORTS";
	private static final String OVERLAY_LIVE = "LIVE";
	private static final String OVERLAY_SHORTS = "SHORTS";
	private static final String BADGE_LIVE = "BADGE_STYLE_TYPE_LIVE_NOW";
	private static final String BADGE_MEMBERS_ONLY = "BADGE_STYLE_TYPE_MEMBERS_ONLY";
	/** The playlist being played ("Up next" when a playlist plays), not suggestions. */
	private static final String ICON_PLAYLISTS = "PLAYLISTS";

	private TvNext() {
	}

	/**
	 * The first shelf with videos in it, which is YouTube's own suggestions for the video. The
	 * shelves after it (recent uploads, live now, mixes) are less about the video.
	 * @param videoId the video playing, left out
	 */
	@NonNull
	public static Page suggestions(@NonNull JsonObject response, @NonNull String videoId) {
		JsonObject pivot = response.getObject("contents").getObject("singleColumnWatchNextResults")
						.getObject("pivot");
		JsonObject list = pivot.has("pivot") ? pivot.getObject("pivot") : pivot.getObject("sectionListRenderer");
		for (Object content : list.getArray("contents")) {
			if (!(content instanceof JsonObject section)) continue;
			JsonObject shelf = section.getObject("shelfRenderer");
			if (shelf.isEmpty() || isPlaylistShelf(shelf)) continue;
			JsonObject horizontal = shelf.getObject("content").getObject("horizontalListRenderer");
			List<Tile> tiles = tiles(horizontal.getArray("items"), videoId);
			if (!tiles.isEmpty()) return new Page(tiles, continuation(horizontal));
		}
		return new Page(List.of(), null);
	}

	/** The next part of a shelf, from a "next" request with its continuation token. */
	@NonNull
	public static Page more(@NonNull JsonObject response, @NonNull String videoId) {
		JsonObject contents = response.getObject("continuationContents");
		for (Object value : contents.values()) {
			if (value instanceof JsonObject part && part.has("items")) {
				return new Page(tiles(part.getArray("items"), videoId), continuation(part));
			}
		}
		return new Page(List.of(), null);
	}

	/** The video the TV app would autoplay next, or null. */
	@Nullable
	public static String autoplayId(@NonNull JsonObject response) {
		JsonArray sets = response.getObject("contents").getObject("singleColumnWatchNextResults")
						.getObject("autoplay").getObject("autoplay").getArray("sets");
		for (Object value : sets) {
			if (!(value instanceof JsonObject set)) continue;
			for (String key : new String[]{"autoplayVideoRenderer", "nextVideoRenderer"}) {
				JsonObject endpoint = YtJson.find(set.getObject(key), "watchEndpoint");
				String id = endpoint == null ? null : endpoint.getString("videoId");
				if (id != null && VIDEO_ID.matcher(id).matches()) return id;
			}
		}
		return null;
	}

	private static boolean isPlaylistShelf(@NonNull JsonObject shelf) {
		JsonObject header = shelf.getObject("headerRenderer").getObject("shelfHeaderRenderer");
		return ICON_PLAYLISTS.equals(header.getObject("icon").getString("iconType"));
	}

	@Nullable
	private static String continuation(@NonNull JsonObject list) {
		for (Object value : list.getArray("continuations")) {
			if (!(value instanceof JsonObject item)) continue;
			String token = item.getObject("nextContinuationData").getString("continuation");
			if (token != null && !token.isBlank()) return token;
		}
		return null;
	}

	@NonNull
	private static List<Tile> tiles(@NonNull JsonArray items, @NonNull String videoId) {
		List<Tile> out = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		seen.add(videoId);
		for (Object value : items) {
			if (!(value instanceof JsonObject item)) continue;
			Tile tile = tile(item.getObject("tileRenderer"));
			if (tile != null && seen.add(tile.videoId())) out.add(tile);
		}
		return out;
	}

	/** A playable regular video's tile; null for Shorts, channels, playlists, members-only. */
	@Nullable
	private static Tile tile(@NonNull JsonObject tile) {
		if (!CONTENT_TYPE_VIDEO.equals(tile.getString("contentType"))) return null;
		if (TILE_STYLE_SHORTS.equals(tile.getString("style"))) return null;
		JsonObject command = tile.getObject("onSelectCommand");
		if (command.has("reelWatchEndpoint")) return null;
		String videoId = command.getObject("watchEndpoint").getString("videoId");
		if (videoId == null) videoId = tile.getString("contentId");
		if (videoId == null || !VIDEO_ID.matcher(videoId).matches()) return null;

		JsonObject metadata = tile.getObject("metadata").getObject("tileMetadataRenderer");
		String title = YtJson.text(metadata.getObject("title"));
		if (title == null || title.isBlank()) return null;

		boolean live = false;
		long duration = -1;
		for (Object value : tile.getObject("header").getObject("tileHeaderRenderer").getArray("thumbnailOverlays")) {
			if (!(value instanceof JsonObject overlay)) continue;
			JsonObject status = overlay.getObject("thumbnailOverlayTimeStatusRenderer");
			if (status.isEmpty()) continue;
			String style = status.getString("style");
			if (OVERLAY_SHORTS.equals(style)) return null;
			if (OVERLAY_LIVE.equals(style)) live = true;
			String text = YtJson.text(status.getObject("text"));
			if (text != null && duration < 0) duration = seconds(text);
		}

		String author = null;
		String channelId = null;
		List<String> details = new ArrayList<>();
		JsonArray lines = metadata.getArray("lines");
		for (int i = 0; i < lines.size(); i++) {
			for (Object value : lines.getObject(i).getObject("lineRenderer").getArray("items")) {
				if (!(value instanceof JsonObject entry)) continue;
				JsonObject item = entry.getObject("lineItemRenderer");
				String badge = item.getObject("badge").getObject("metadataBadgeRenderer").getString("style");
				if (BADGE_MEMBERS_ONLY.equals(badge)) return null;
				if (BADGE_LIVE.equals(badge)) live = true;
				JsonObject textObject = item.getObject("text");
				String text = textObject.isEmpty() ? null : YtJson.text(textObject);
				if (text == null || isSeparator(text)) continue;
				if (i == 0) {
					if (author == null) author = text.trim();
					if (channelId == null) channelId = channelId(textObject);
				} else {
					details.add(text.trim());
				}
			}
		}
		if (live) duration = -1;
		String views = live || details.isEmpty() ? null : details.get(0);
		String published = live || details.size() < 2 ? null : details.get(1);
		return new Tile(videoId, title.trim(), author, channelId, duration, views, published, live);
	}

	@Nullable
	private static String channelId(@NonNull JsonObject text) {
		for (Object value : text.getArray("runs")) {
			if (!(value instanceof JsonObject run)) continue;
			String id = run.getObject("navigationEndpoint").getObject("browseEndpoint").getString("browseId");
			if (id != null && CHANNEL_ID.matcher(id).matches()) return id;
		}
		return null;
	}

	private static boolean isSeparator(@NonNull String text) {
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (!Character.isWhitespace(c) && c != '•' && c != '·') return false;
		}
		return true;
	}

	/** "4:36:02", "12:05" as seconds; -1 if it isn't a duration. */
	static long seconds(@NonNull String text) {
		String[] parts = text.trim().split(":");
		if (parts.length < 2 || parts.length > 3) return -1;
		long total = 0;
		for (String part : parts) {
			if (part.isEmpty() || part.length() > 4) return -1;
			for (int i = 0; i < part.length(); i++) {
				if (part.charAt(i) < '0' || part.charAt(i) > '9') return -1;
			}
			total = total * 60 + Long.parseLong(part);
		}
		return total;
	}
}
