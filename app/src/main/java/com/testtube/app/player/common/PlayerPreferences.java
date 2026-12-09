package com.testtube.app.player.common;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.google.gson.Gson;
import com.tencent.mmkv.MMKV;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

public final class PlayerPreferences {
	private static final String KEY_VIDEO_QUALITY = "video_quality";
	private static final String KEY_VIDEO_QUALITY_WIFI = "video_quality_wifi";
	private static final String KEY_VIDEO_QUALITY_MOBILE = "video_quality_mobile";
	private static final String KEY_LOOP_MODE = "loop_mode";
	private static final String KEY_LOOP_ENABLED = "loop_enabled";
	private static final String KEY_SUBTITLE_ENABLED = "subtitle_enabled";
	private static final String KEY_SUBTITLE_LANGUAGE = "subtitle_language";
	private static final String PREFIX_PROGRESS = "progress:";
	private static final String KEY_RECENTLY_PLAYED = "recently_played";
	private static final int RECENTLY_PLAYED_LIMIT = 500;
	private static final long RECENTLY_PLAYED_WINDOW_MS = 24L * 60 * 60 * 1000;

	private static final long PROGRESS_EXPIRY_MS = TimeUnit.DAYS.toMillis(3);

	@NonNull
	private final MMKV mmkv;
	@NonNull
	private final Gson gson;
	@Nullable
	private List<Played> recentlyPlayed;
	@NonNull
	private final MutableLiveData<PlayerLoopMode> loopModeState;
	@NonNull
	private final BooleanSupplier onMobileData;

	public static final String[] QUALITIES = {"144p", "240p", "360p", "480p", "720p", "1080p", "1440p", "2160p"};
	public static final String DEFAULT_QUALITY_WIFI = "720p";
	public static final String DEFAULT_QUALITY_MOBILE = "480p";

	public PlayerPreferences(@NonNull MMKV mmkv, @NonNull Gson gson, @NonNull BooleanSupplier onMobileData) {
		this.mmkv = mmkv;
		this.gson = gson;
		this.onMobileData = onMobileData;
		this.loopModeState = new MutableLiveData<>(readLoopMode());
	}

	@NonNull
	public String getPreferredQuality() {
		return getQuality(onMobileData.getAsBoolean());
	}

	public void setPreferredQuality(@NonNull String quality) {
		setQuality(onMobileData.getAsBoolean(), quality);
	}

	@NonNull
	public String getQuality(boolean mobile) {
		String quality = mmkv.decodeString(mobile ? KEY_VIDEO_QUALITY_MOBILE : KEY_VIDEO_QUALITY_WIFI, null);
		if (quality != null && !quality.isBlank()) return quality;
		String legacy = mmkv.decodeString(KEY_VIDEO_QUALITY, null);
		if (legacy != null && !legacy.isBlank()) return legacy;
		return mobile ? DEFAULT_QUALITY_MOBILE : DEFAULT_QUALITY_WIFI;
	}

	public void setQuality(boolean mobile, @NonNull String quality) {
		mmkv.encode(mobile ? KEY_VIDEO_QUALITY_MOBILE : KEY_VIDEO_QUALITY_WIFI, quality);
	}

	@NonNull
	public PlayerLoopMode getLoopMode() {
		return readLoopMode();
	}

	public void setLoopMode(@NonNull PlayerLoopMode mode) {
		mmkv.encode(KEY_LOOP_MODE, mode.persistedValue());
		mmkv.encode(KEY_LOOP_ENABLED, mode == PlayerLoopMode.LOOP_ONE);
		loopModeState.postValue(mode);
	}

	@NonNull
	public LiveData<PlayerLoopMode> getLoopModeState() {
		return loopModeState;
	}

	@NonNull
	private PlayerLoopMode readLoopMode() {
		int persistedMode = mmkv.decodeInt(KEY_LOOP_MODE, Integer.MIN_VALUE);
		if (persistedMode != Integer.MIN_VALUE) {
			return PlayerLoopMode.fromPersistedValue(persistedMode);
		}
		return mmkv.decodeBool(KEY_LOOP_ENABLED, false) ? PlayerLoopMode.LOOP_ONE : PlayerLoopMode.PLAYLIST_NEXT;
	}

	public boolean isSubtitleEnabled() {
		return mmkv.decodeBool(KEY_SUBTITLE_ENABLED, false);
	}

	public void setSubtitleEnabled(boolean enabled) {
		mmkv.encode(KEY_SUBTITLE_ENABLED, enabled);
	}

	@Nullable
	public String getSubtitleLanguage() {
		return mmkv.decodeString(KEY_SUBTITLE_LANGUAGE, null);
	}

	public void setSubtitleLanguage(@Nullable String language) {
		mmkv.encode(KEY_SUBTITLE_LANGUAGE, language);
	}

	public long getResumePosition(@Nullable String videoId) {
		if (videoId == null) return 0;
		String key = PREFIX_PROGRESS + videoId;
		String json = mmkv.decodeString(key, null);
		if (json == null) return 0;
		Progress progress;
		try {
			progress = gson.fromJson(json, Progress.class);
		} catch (RuntimeException e) {
			progress = null;
		}
		if (progress == null || System.currentTimeMillis() - progress.timestamp > PROGRESS_EXPIRY_MS) {
			mmkv.removeValueForKey(key);
			return 0;
		}
		return progress.position;
	}

	public void persistProgress(@Nullable String videoId, long positionMs) {
		if (videoId == null) return;
		mmkv.encode(PREFIX_PROGRESS + videoId, gson.toJson(new Progress(positionMs, System.currentTimeMillis())));
	}

	public void clearProgress(@Nullable String videoId) {
		if (videoId == null || videoId.isBlank()) return;
		mmkv.removeValueForKey(PREFIX_PROGRESS + videoId);
	}

	public synchronized void recordPlayed(@Nullable String videoId) {
		if (videoId == null || videoId.isBlank()) return;
		long now = System.currentTimeMillis();
		List<Played> entries = recentlyPlayed();
		entries.removeIf(entry -> videoId.equals(entry.id) || now - entry.at > RECENTLY_PLAYED_WINDOW_MS);
		entries.add(new Played(videoId, now));
		while (entries.size() > RECENTLY_PLAYED_LIMIT) {
			entries.remove(0);
		}
		mmkv.encode(KEY_RECENTLY_PLAYED, gson.toJson(entries.toArray(new Played[0])));
	}

	public synchronized boolean wasRecentlyPlayed(@Nullable String videoId) {
		if (videoId == null || videoId.isBlank()) return false;
		long now = System.currentTimeMillis();
		for (Played entry : recentlyPlayed()) {
			if (videoId.equals(entry.id) && now - entry.at <= RECENTLY_PLAYED_WINDOW_MS) return true;
		}
		return false;
	}

	public synchronized void clearPlayed() {
		recentlyPlayed = new ArrayList<>();
		mmkv.removeValueForKey(KEY_RECENTLY_PLAYED);
		String[] keys = mmkv.allKeys();
		if (keys == null) return;
		for (String key : keys) {
			if (key.startsWith(PREFIX_PROGRESS)) mmkv.removeValueForKey(key);
		}
	}

	@NonNull
	private List<Played> recentlyPlayed() {
		List<Played> cached = recentlyPlayed;
		if (cached != null) return cached;
		List<Played> out = new ArrayList<>();
		String json = mmkv.decodeString(KEY_RECENTLY_PLAYED, null);
		if (json != null && !json.isBlank()) {
			try {
				Played[] entries = gson.fromJson(json, Played[].class);
				if (entries != null) {
					for (Played entry : entries) {
						if (entry != null && entry.id != null) out.add(entry);
					}
				}
			} catch (RuntimeException ignored) {
				mmkv.removeValueForKey(KEY_RECENTLY_PLAYED);
			}
		}
		recentlyPlayed = out;
		return out;
	}

	@NonNull
	public Set<String> getSponsorBlockCategories() {
		return Set.of("sponsor", "selfpromo", "poi_highlight");
	}

	static class Progress {
		private long position;
		private long timestamp;

		Progress() {
		}

		Progress(long position, long timestamp) {
			this.position = position;
			this.timestamp = timestamp;
		}
	}

	static class Played {
		private String id;
		private long at;

		Played() {
		}

		Played(String id, long at) {
			this.id = id;
			this.at = at;
		}
	}
}
