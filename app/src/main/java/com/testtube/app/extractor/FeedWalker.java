package com.testtube.app.extractor;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.testtube.app.AppSettings;
import com.testtube.app.extractor.youtube.FeedJson;

import org.schabi.newpipe.extractor.playlist.PlaylistInfoItemExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeMixOrPlaylistLockupInfoItemExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeReelInfoItemExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeShortsLockupInfoItemExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemLockupExtractor;
import org.schabi.newpipe.extractor.stream.StreamInfoItemExtractor;
import org.schabi.newpipe.extractor.stream.StreamType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Walks a browse, search or next response for its videos and playlists, in page order, and the
 * next page's token. What to skip and where tokens are is in {@link FeedJson} (tested without
 * Android); each video goes through NewPipe's item readers.
 */
final class FeedWalker {
	/** Deepest nesting walked; real responses stay well under it. */
	private static final int MAX_DEPTH = 48;

	@NonNull
	final List<FeedItem> items = new ArrayList<>();
	@NonNull
	private final Set<String> seen = new HashSet<>();
	private final boolean shorts;
	@Nullable
	String continuation;

	FeedWalker() {
		this(AppSettings.showShorts());
	}

	/** @param shorts collect Shorts */
	FeedWalker(boolean shorts) {
		this.shorts = shorts;
	}

	void walk(@Nullable Object node, int depth) {
		if (depth > MAX_DEPTH || node == null) return;
		if (node instanceof JsonArray array) {
			for (Object child : array) walk(child, depth + 1);
			return;
		}
		if (!(node instanceof JsonObject object)) return;
		for (Map.Entry<String, Object> entry : object.entrySet()) {
			String key = entry.getKey();
			Object value = entry.getValue();
			if (FeedJson.skips(key, shorts) || !(value instanceof JsonObject || value instanceof JsonArray)) {
				continue;
			}
			switch (key) {
				case "videoRenderer", "gridVideoRenderer", "compactVideoRenderer" ->
								addVideo(new YoutubeStreamInfoItemExtractor((JsonObject) value, null));
				case "reelItemRenderer" -> addVideo(new YoutubeReelInfoItemExtractor((JsonObject) value));
				case "shortsLockupViewModel" ->
								addVideo(new YoutubeShortsLockupInfoItemExtractor((JsonObject) value));
				case "lockupViewModel" -> addLockup((JsonObject) value);
				case "continuationItemRenderer" -> readContinuation((JsonObject) value);
				default -> walk(value, depth + 1);
			}
		}
	}

	private void addLockup(@NonNull JsonObject lockup) {
		switch (FeedJson.lockup(lockup)) {
			case VIDEO -> addVideo(new YoutubeStreamInfoItemLockupExtractor(lockup, null));
			case PLAYLIST -> addPlaylist(new YoutubeMixOrPlaylistLockupInfoItemExtractor(lockup));
			case OTHER -> {
			}
		}
	}

	private void addVideo(@NonNull StreamInfoItemExtractor extractor) {
		try {
			if (extractor.isAd()) return;
			boolean shortForm = extractor.isShortFormContent();
			if (shortForm && !shorts) return;
			String videoId = YoutubeExtractor.getVideoId(extractor.getUrl());
			if (videoId == null || !seen.add(videoId)) return;
			StreamType type = safeType(extractor);
			long duration = safeDuration(extractor);
			String published = safePublished(extractor);
			// no duration, not live, no views, no date: promo, not a video. Shorts never have a duration
			// or date in lists, so they're exempt.
			if (!shortForm && duration <= 0 && !FeedClient.isLive(type) && safeViews(extractor) < 0
							&& (published == null || published.isBlank())) {
				return;
			}
			items.add(new FeedItem(FeedItem.Kind.VIDEO, FeedClient.watchUrl(videoId), videoId,
							extractor.getName(), safeUploader(extractor), FeedClient.mobile(safeUploaderUrl(extractor)),
							FeedItem.thumbnailFor(videoId), duration, safeViews(extractor),
							published, FeedClient.isLive(type), shortForm, safeAvatar(extractor)));
		} catch (Exception ignored) {
			// skip malformed entries
		}
	}

	private void addPlaylist(@NonNull PlaylistInfoItemExtractor extractor) {
		try {
			String url = FeedClient.mobile(extractor.getUrl());
			if (url == null || !seen.add(url)) return;
			String author;
			try {
				author = extractor.getUploaderName();
			} catch (Exception e) {
				author = null;
			}
			long count;
			try {
				count = extractor.getStreamCount();
			} catch (Exception e) {
				count = -1L;
			}
			items.add(new FeedItem(FeedItem.Kind.PLAYLIST, url, null, extractor.getName(), author,
							null, FeedClient.image(extractor.getThumbnails()), -1L, count, null, false));
		} catch (Exception ignored) {
			// skip unexpected shapes
		}
	}

	private void readContinuation(@NonNull JsonObject renderer) {
		if (continuation == null) continuation = FeedJson.continuation(renderer);
	}

	@Nullable
	private static StreamType safeType(@NonNull StreamInfoItemExtractor extractor) {
		try {
			return extractor.getStreamType();
		} catch (Exception e) {
			return null;
		}
	}

	@Nullable
	private static String safeUploader(@NonNull StreamInfoItemExtractor extractor) {
		try {
			return extractor.getUploaderName();
		} catch (Exception e) {
			return null;
		}
	}

	@Nullable
	private static String safeUploaderUrl(@NonNull StreamInfoItemExtractor extractor) {
		try {
			return extractor.getUploaderUrl();
		} catch (Exception e) {
			return null;
		}
	}

	@Nullable
	private static String safeAvatar(@NonNull StreamInfoItemExtractor extractor) {
		try {
			return FeedClient.avatar(extractor.getUploaderAvatars());
		} catch (Exception e) {
			return null;
		}
	}

	private static long safeDuration(@NonNull StreamInfoItemExtractor extractor) {
		try {
			return extractor.getDuration();
		} catch (Exception e) {
			return -1L;
		}
	}

	private static long safeViews(@NonNull StreamInfoItemExtractor extractor) {
		try {
			return extractor.getViewCount();
		} catch (Exception e) {
			return -1L;
		}
	}

	@Nullable
	private static String safePublished(@NonNull StreamInfoItemExtractor extractor) {
		try {
			String text = extractor.getTextualUploadDate();
			return text == null || text.isBlank() ? null : text.trim();
		} catch (Exception e) {
			return null;
		}
	}
}
