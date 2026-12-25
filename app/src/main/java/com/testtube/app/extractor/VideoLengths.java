package com.testtube.app.extractor;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public final class VideoLengths extends LookupCache<Long> {
	private static final long CHANNEL_RETRY_MS = TimeUnit.HOURS.toMillis(6);
	private static final int MAX_CHANNELS_PER_RUN = 150;
	private static final char SEPARATOR = ' ';

	public interface Source {
		@NonNull
		Map<String, Long> channelLengths(@NonNull String channelId) throws Exception;
	}

	private static final class Holder {
		static final VideoLengths INSTANCE = new VideoLengths();
	}

	@NonNull
	private final Map<String, Long> channelLoadedAt = new ConcurrentHashMap<>();
	@Nullable
	private volatile Source source;

	private VideoLengths() {
		super("VideoLengths", "video_lengths", 20_000, TimeUnit.DAYS.toMillis(365), Integer.MAX_VALUE, false);
	}

	@NonNull
	public static VideoLengths get() {
		return Holder.INSTANCE;
	}

	public void setSource(@Nullable Source source) {
		this.source = source;
		setLoader(source != null ? this::load : null);
	}

	public long find(@Nullable String videoId) {
		Long seconds = findFor(videoId);
		return seconds != null ? seconds : 0L;
	}

	public void remember(@Nullable String videoId, long seconds) {
		if (seconds > 0) rememberFor(videoId, seconds);
	}

	public void request(@Nullable String videoId, @Nullable String channelUrl) {
		String channelId = LocalSubscriptions.channelIdOf(channelUrl);
		if (videoId == null || videoId.isBlank() || channelId == null) return;
		request(videoId + SEPARATOR + channelId);
	}

	@Nullable
	private synchronized Long load(@NonNull String request) throws Exception {
		int split = request.indexOf(SEPARATOR);
		Source current = source;
		if (split <= 0 || current == null) return null;
		String videoId = request.substring(0, split);
		String channelId = request.substring(split + 1);
		Long known = findFor(videoId);
		if (known != null) return known;
		long now = System.currentTimeMillis();
		Long loadedAt = channelLoadedAt.get(channelId);
		if (loadedAt != null && now - loadedAt < CHANNEL_RETRY_MS) return null;
		if (channelLoadedAt.size() >= MAX_CHANNELS_PER_RUN) return null;
		channelLoadedAt.put(channelId, now);
		Map<String, Long> lengths = current.channelLengths(channelId);
		for (Map.Entry<String, Long> length : lengths.entrySet()) {
			if (!videoId.equals(length.getKey())) remember(length.getKey(), length.getValue());
		}
		return lengths.get(videoId);
	}

	@Nullable
	@Override
	String keyOf(@NonNull String request) {
		int split = request.indexOf(SEPARATOR);
		String videoId = split < 0 ? request : request.substring(0, split);
		return videoId.isBlank() ? null : videoId;
	}

	@Nullable
	@Override
	Long clean(@Nullable Long seconds) {
		return seconds != null && seconds > 0 ? seconds : null;
	}

	@NonNull
	@Override
	String encode(@NonNull Long seconds) {
		return Long.toString(seconds);
	}

	@NonNull
	@Override
	Long decode(@NonNull String stored) {
		return Long.parseLong(stored);
	}
}
