package com.testtube.app.player.engine;

import android.net.Uri;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.CacheWriter;
import androidx.media3.exoplayer.dash.DashUtil;
import androidx.media3.exoplayer.dash.manifest.AdaptationSet;
import androidx.media3.exoplayer.dash.manifest.DashManifest;
import androidx.media3.exoplayer.dash.manifest.DashManifestParser;
import androidx.media3.exoplayer.dash.manifest.Representation;
import androidx.media3.extractor.ChunkIndex;

import com.testtube.app.extractor.PlaybackMode;
import com.testtube.app.extractor.PlaybackPlan;
import com.testtube.app.extractor.StreamCandidate;
import com.testtube.app.util.Threads;

import org.schabi.newpipe.extractor.services.youtube.ItagItem;
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeProgressiveDashManifestCreator;
import org.schabi.newpipe.extractor.stream.Stream;

import java.io.ByteArrayInputStream;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;

@UnstableApi
final class SkipWarmer {
	private static final String TAG = "SkipWarmer";
	private static final long WARM_US = 10_000_000L;
	private static final long MAX_VIDEO_BYTES = 12L * 1024 * 1024;
	private static final long MAX_AUDIO_BYTES = 1024L * 1024;
	private static final int MAX_WARMED = 64;
	private static final long LAND_EARLY_US = 500_000L;
	private static final long LAND_LATE_US = 1_500_000L;

	private record Target(@NonNull DataSpec spec, long landingUs) {
	}

	@Nullable
	private final CacheDataSource.Factory cache;
	@NonNull
	private final Set<String> warmed = new HashSet<>();
	@NonNull
	private final Map<String, Long> landings = new ConcurrentHashMap<>();
	@NonNull
	private final ExecutorService executor = Threads.serialLowPriority("testtube-skip-warm");
	private final Object lock = new Object();
	private long generation;
	@Nullable
	private CacheWriter writer;

	SkipWarmer(@Nullable CacheDataSource.Factory cache) {
		this.cache = cache;
	}

	void warm(@NonNull PlaybackPlan plan, long durationSeconds, long positionMs) {
		CacheDataSource.Factory factory = cache;
		if (factory == null || plan.getMode() != PlaybackMode.ADAPTIVE) return;
		StreamCandidate videoCandidate = plan.getVideoCandidate();
		StreamCandidate audioCandidate = plan.getAudioCandidate();
		Stream video = videoCandidate != null ? videoCandidate.getVideoStream() : null;
		Stream audio = audioCandidate != null ? audioCandidate.getAudioStream() : null;
		if (video == null || audio == null) return;
		String key = keyOf(video, positionMs);
		long token;
		synchronized (lock) {
			if (warmed.size() >= MAX_WARMED || !warmed.add(key)) return;
			token = generation;
		}
		long positionUs = positionMs * 1000L;
		try {
			executor.execute(() -> {
				if (write(factory, video, durationSeconds, positionUs, MAX_VIDEO_BYTES, token, key)) {
					Long landingMs = landings.get(key);
					write(factory, audio, durationSeconds, landingMs != null ? landingMs * 1000L : positionUs,
									MAX_AUDIO_BYTES, token, null);
				}
			});
		} catch (RejectedExecutionException released) {
		}
	}

	long landing(@Nullable PlaybackPlan plan, long positionMs) {
		StreamCandidate candidate = plan != null ? plan.getVideoCandidate() : null;
		Stream video = candidate != null ? candidate.getVideoStream() : null;
		Long landingMs = video != null ? landings.get(keyOf(video, positionMs)) : null;
		return landingMs != null ? landingMs : positionMs;
	}

	@NonNull
	private static String keyOf(@NonNull Stream video, long positionMs) {
		return video.getContent() + '@' + positionMs;
	}

	void cancel() {
		synchronized (lock) {
			generation++;
			warmed.clear();
			landings.clear();
			if (writer != null) {
				writer.cancel();
				writer = null;
			}
		}
	}

	void release() {
		cancel();
		executor.shutdownNow();
	}

	private boolean write(@NonNull CacheDataSource.Factory factory, @NonNull Stream stream, long durationSeconds,
	                      long positionUs, long maxBytes, long token, @Nullable String landingKey) {
		CacheWriter current = null;
		try {
			Target target = targetFor(factory, stream, durationSeconds, positionUs, maxBytes, landingKey != null);
			if (target == null) return true;
			current = new CacheWriter(factory.createDataSource(), target.spec(), null, null);
			synchronized (lock) {
				if (token != generation) return false;
				writer = current;
				if (landingKey != null) landings.put(landingKey, (target.landingUs() + 999L) / 1000L);
			}
			current.cache();
		} catch (InterruptedIOException e) {
			return false;
		} catch (Exception e) {
			Log.w(TAG, "could not warm the skip target", e);
		} finally {
			synchronized (lock) {
				if (current != null && writer == current) writer = null;
			}
		}
		return true;
	}

	@Nullable
	private static Target targetFor(@NonNull CacheDataSource.Factory factory, @NonNull Stream stream,
	                                long durationSeconds, long positionUs, long maxBytes, boolean snap)
					throws Exception {
		ItagItem itag = stream.getItagItem();
		String content = stream.getContent();
		if (itag == null || content == null || content.isBlank() || itag.getIndexStart() < 0 || itag.getIndexEnd() < 0) {
			return null;
		}
		String url = content.trim();
		String manifest = YoutubeProgressiveDashManifestCreator.fromProgressiveStreamingUrl(url, itag, durationSeconds);
		DashManifest parsed = new DashManifestParser().parse(Uri.parse(url),
						new ByteArrayInputStream(manifest.getBytes(StandardCharsets.UTF_8)));
		if (parsed.getPeriodCount() == 0 || parsed.getPeriod(0).adaptationSets.isEmpty()) return null;
		AdaptationSet tracks = parsed.getPeriod(0).adaptationSets.get(0);
		if (tracks.representations.isEmpty()) return null;
		Representation representation = tracks.representations.get(0);
		ChunkIndex index = DashUtil.loadChunkIndex(factory.createDataSource(), tracks.type, representation);
		if (index == null || index.length == 0 || representation.baseUrls.isEmpty()) return null;
		int first = index.getChunkIndex(positionUs);
		long landingUs = positionUs;
		if (snap && positionUs - index.timesUs[first] <= LAND_EARLY_US) {
			landingUs = index.timesUs[first];
		} else if (snap && first + 1 < index.length && index.timesUs[first + 1] - positionUs <= LAND_LATE_US) {
			first++;
			landingUs = index.timesUs[first];
		}
		long bytes = 0L;
		for (int i = first; i < index.length; i++) {
			if (i > first && (bytes + index.sizes[i] > maxBytes || index.timesUs[i] >= positionUs + WARM_US)) break;
			bytes += index.sizes[i];
		}
		if (bytes <= 0L) return null;
		return new Target(new DataSpec.Builder()
						.setUri(Uri.parse(representation.baseUrls.get(0).url))
						.setPosition(index.offsets[first])
						.setLength(bytes)
						.build(), landingUs);
	}
}
