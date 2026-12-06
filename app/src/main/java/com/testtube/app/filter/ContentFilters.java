package com.testtube.app.filter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.testtube.app.AppSettings;
import com.testtube.app.extractor.FeedItem;
import com.tencent.mmkv.MMKV;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Watch progress per video (for greying out), blocked channels and, if enabled, the AI list with
 * the channels allowed past it.
 */
public final class ContentFilters {
	private static final String WATCH_STORE_ID = "testtube_watch_history";
	private static final String KEY_BLOCKED_CHANNELS = "blocked_channels";
	private static final String KEY_AI_ALLOWED_CHANNELS = "ai_allowed_channels";
	private static final String KEY_WATCHED_THRESHOLD = "watched_threshold_percent";
	public static final int DEFAULT_WATCHED_THRESHOLD = 75;
	public static final int MIN_WATCHED_THRESHOLD = 50;
	public static final int MAX_WATCHED_THRESHOLD = 100;
	private static final int MAX_WATCH_ENTRIES = 20_000;
	private static final int PRUNE_TO_ENTRIES = 18_000;
	private static final int PERCENT_BITS = 7;
	private static final long PERCENT_MASK = (1L << PERCENT_BITS) - 1L;
	private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
	/** What YouTube puts between a channel name and extra text ("Name • 1M views"). */
	static final Pattern NAME_SEPARATOR = Pattern.compile("[•·|]");
	private static final Pattern WHITESPACE = Pattern.compile("\\s+");

	@NonNull
	private final MMKV watchStore;
	@NonNull
	private final MMKV mmkv;
	@NonNull
	private final AiChannelList aiChannels;
	@NonNull
	private final ChannelList blocked;
	/** Channels shown even when on the AI list. */
	@NonNull
	private final ChannelList aiAllowed;
	/** Read once, -1 until then. Every row asks. */
	private volatile int threshold = -1;

	public ContentFilters(@NonNull MMKV mmkv, @NonNull Gson gson, @NonNull AiChannelList aiChannels) {
		this.mmkv = mmkv;
		this.aiChannels = aiChannels;
		this.blocked = new ChannelList(mmkv, gson, KEY_BLOCKED_CHANNELS);
		this.aiAllowed = new ChannelList(mmkv, gson, KEY_AI_ALLOWED_CHANNELS);
		this.watchStore = MMKV.mmkvWithID(WATCH_STORE_ID);
	}

	public static boolean isVideoId(@Nullable String videoId) {
		return videoId != null && VIDEO_ID.matcher(videoId).matches();
	}

	private static long pack(int percent, long epochSeconds) {
		return (epochSeconds << PERCENT_BITS) | (percent & PERCENT_MASK);
	}

	private static int percentOf(long packed) {
		return (int) (packed & PERCENT_MASK);
	}

	private static long timeOf(long packed) {
		return packed >>> PERCENT_BITS;
	}

	/** Records progress. Only ever goes up. */
	public void recordProgress(@Nullable String videoId, long positionMs, long durationMs) {
		if (!isVideoId(videoId) || durationMs <= 0L || positionMs < 0L) return;
		int percent = (int) Math.min(100L, Math.max(0L, positionMs * 100L / durationMs));
		synchronized (this) {
			long stored = watchStore.decodeLong(videoId, -1L);
			if (stored >= 0L && percentOf(stored) >= percent) return;
			watchStore.encode(videoId, pack(percent, System.currentTimeMillis() / 1000L));
			pruneIfNeeded();
		}
	}

	public synchronized void markWatched(@Nullable String videoId) {
		if (!isVideoId(videoId)) return;
		watchStore.encode(videoId, pack(100, System.currentTimeMillis() / 1000L));
		pruneIfNeeded();
	}

	/** Forgets every watched mark and how far each video was played. */
	public synchronized void clearWatched() {
		watchStore.clearAll();
	}

	public synchronized void markUnwatched(@Nullable String videoId) {
		if (!isVideoId(videoId)) return;
		watchStore.removeValueForKey(videoId);
	}

	public synchronized int watchedPercent(@Nullable String videoId) {
		if (!isVideoId(videoId)) return 0;
		long stored = watchStore.decodeLong(videoId, -1L);
		return stored < 0L ? 0 : percentOf(stored);
	}

	/** Percent played that counts as watched. */
	public int watchedThreshold() {
		int percent = threshold;
		if (percent < 0) {
			percent = clampThreshold(mmkv.decodeInt(KEY_WATCHED_THRESHOLD, DEFAULT_WATCHED_THRESHOLD));
			threshold = percent;
		}
		return percent;
	}

	public void setWatchedThreshold(int percent) {
		int clamped = clampThreshold(percent);
		threshold = clamped;
		mmkv.encode(KEY_WATCHED_THRESHOLD, clamped);
	}

	private static int clampThreshold(int percent) {
		return Math.max(MIN_WATCHED_THRESHOLD, Math.min(MAX_WATCHED_THRESHOLD, percent));
	}

	public boolean isWatched(@Nullable String videoId) {
		return watchedPercent(videoId) >= watchedThreshold();
	}

	private void pruneIfNeeded() {
		if (watchStore.count() <= MAX_WATCH_ENTRIES) return;
		String[] keys = watchStore.allKeys();
		if (keys == null) return;
		List<String> ordered = new ArrayList<>(Arrays.asList(keys));
		ordered.sort(Comparator.comparingLong(key -> timeOf(watchStore.decodeLong(key, 0L))));
		int remove = ordered.size() - PRUNE_TO_ENTRIES;
		for (int i = 0; i < remove; i++) {
			watchStore.removeValueForKey(ordered.get(i));
		}
	}

	/** Channel link to path, e.g. "/@handle" or "/channel/UCxxxx". */
	@Nullable
	public static String channelPath(@Nullable String url) {
		if (url == null || url.isBlank()) return null;
		String path;
		try {
			URI uri = URI.create(url.trim());
			path = uri.getRawPath();
			if (path == null || path.isBlank()) {
				path = url.trim();
			}
		} catch (IllegalArgumentException e) {
			path = url.trim();
		}
		String[] parts = path.split("/");
		for (int i = 0; i < parts.length; i++) {
			String part = parts[i];
			if (part.startsWith("@") && part.length() > 1) {
				return "/" + part.toLowerCase(Locale.ROOT);
			}
			if (("channel".equals(part) || "c".equals(part) || "user".equals(part))
							&& i + 1 < parts.length && !parts[i + 1].isBlank()) {
				return "/" + part + "/" + parts[i + 1].toLowerCase(Locale.ROOT);
			}
		}
		return null;
	}

	@NonNull
	public static String normalizeName(@Nullable String name) {
		if (name == null) return "";
		String first = NAME_SEPARATOR.split(name, 2)[0];
		return WHITESPACE.matcher(first.trim()).replaceAll(" ").toLowerCase(Locale.ROOT);
	}

	/** Blocks a channel. False if there's neither a usable name nor a link. */
	public boolean blockChannel(@Nullable String name, @Nullable String url, @Nullable String altUrl) {
		return blocked.add(name, url, altUrl);
	}

	/** Whether the AI filter is on. */
	public boolean aiFilterEnabled() {
		return aiChannels.isEnabled();
	}

	/** On the AI list (whether or not it's allowed past it). */
	public boolean isAiListed(@Nullable String url) {
		return aiChannels.matches(channelPath(url));
	}

	/** Allowed past the AI filter: shows even when on the AI list. */
	public boolean isAiAllowed(@Nullable String name, @Nullable String url) {
		return aiAllowed.contains(name, url);
	}

	/** Lets a channel past the AI filter. False if there's neither a usable name nor a link. */
	public boolean allowPastAi(@Nullable String name, @Nullable String url, @Nullable String altUrl) {
		return aiAllowed.add(name, url, altUrl);
	}

	/** The AI filter applies to the channel again. */
	public void removeAiAllowed(@Nullable String name, @Nullable String url) {
		aiAllowed.remove(name, url);
	}

	/** Channels allowed past the AI filter, in the order they were added. */
	@NonNull
	public List<ListedChannel> aiAllowedChannels() {
		return aiAllowed.all();
	}

	public void removeAiAllowed(@NonNull List<ListedChannel> channels) {
		aiAllowed.removeAll(channels);
	}

	/** Where a list is shown, which decides the channel blocks that apply to it. */
	public enum Scope {
		/** Home, search, suggestions, Shorts and autoplay: your blocks and the AI list (minus exceptions). */
		EVERYWHERE,
		/** Channels you follow were your choice: only your own blocks. */
		FOLLOWED,
		/** A channel's own page was opened on purpose and is all that channel: nothing. */
		CHANNEL_PAGE
	}

	/** The one rule for whether a channel's videos are hidden in {@code scope}. */
	public boolean hides(@Nullable String name, @Nullable String url, @NonNull Scope scope) {
		return switch (scope) {
			case EVERYWHERE -> (aiChannels.matches(channelPath(url)) && !aiAllowed.contains(name, url))
							|| isBlockedByUser(name, url);
			case FOLLOWED -> isBlockedByUser(name, url);
			case CHANNEL_PAGE -> false;
		};
	}

	/** Cards to show in {@code scope}: drops Shorts when they're off, then hidden channels. */
	@NonNull
	public List<FeedItem> visible(@NonNull List<FeedItem> items, @NonNull Scope scope) {
		boolean shorts = AppSettings.showShorts();
		List<FeedItem> out = new ArrayList<>(items.size());
		for (FeedItem item : items) {
			if (item.shortForm() && !shorts) continue;
			if (hides(item.author(), item.authorUrl(), scope)) continue;
			out.add(item);
		}
		return out;
	}

	private boolean isBlockedByUser(@Nullable String name, @Nullable String url) {
		return blocked.contains(name, url);
	}
}
