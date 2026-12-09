package com.testtube.app.player.engine;

import android.content.Context;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.FileDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.cache.CacheDataSink;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.SimpleCache;
import androidx.media3.exoplayer.dash.DashMediaSource;
import androidx.media3.exoplayer.dash.DefaultDashChunkSource;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;

import com.testtube.app.Constant;
import com.testtube.app.player.engine.datasource.StreamHttp;

import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeOtfDashManifestCreator;
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubePostLiveStreamDvrDashManifestCreator;
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeProgressiveDashManifestCreator;

@UnstableApi
final class PlayerDataSource {
	private static final int MANIFEST_CACHE_SIZE = 500;
	private static final int PROGRESSIVE_LOAD_INTERVAL_BYTES = 128 * 1024;

	@Nullable
	private final SimpleCache cache;
	@NonNull
	private final HttpDataSource.Factory liveHttp;
	@NonNull
	private final HttpDataSource.Factory ytDashHttp;
	@NonNull
	private final HttpDataSource.Factory ytProgressiveHttp;

	PlayerDataSource(@NonNull Context context, @Nullable SimpleCache cache) {
		this.cache = cache;
		liveHttp = StreamHttp.plain(context, Constant.USER_AGENT, 30_000, 45_000);
		ytDashHttp = StreamHttp.youtube(context, Constant.DESKTOP_USER_AGENT, 30_000, true, true);
		ytProgressiveHttp = StreamHttp.youtube(context, Constant.DESKTOP_USER_AGENT, 30_000, false, true);
		YoutubeProgressiveDashManifestCreator.getCache().setMaximumSize(MANIFEST_CACHE_SIZE);
		YoutubeOtfDashManifestCreator.getCache().setMaximumSize(MANIFEST_CACHE_SIZE);
		YoutubePostLiveStreamDvrDashManifestCreator.getCache().setMaximumSize(MANIFEST_CACHE_SIZE);
	}

	@NonNull
	HlsMediaSource.Factory liveHlsFactory() {
		return new HlsMediaSource.Factory(liveHttp)
						.setAllowChunklessPreparation(true);
	}

	@NonNull
	DashMediaSource.Factory liveYoutubeDashFactory() {
		return new DashMediaSource.Factory(
						new DefaultDashChunkSource.Factory(liveHttp),
						liveHttp)
						.setManifestParser(new YoutubeDashLiveManifestParser());
	}

	@NonNull
	DashMediaSource.Factory youtubeProgressiveDashFactory() {
		return new DashMediaSource.Factory(maybeCache(ytDashHttp));
	}

	@NonNull
	ProgressiveMediaSource.Factory youtubeProgressiveFactory() {
		return new ProgressiveMediaSource.Factory(progressiveSource())
						.setContinueLoadingCheckIntervalBytes(PROGRESSIVE_LOAD_INTERVAL_BYTES);
	}

	@NonNull
	DataSource.Factory progressiveSource() {
		return maybeCache(ytProgressiveHttp);
	}

	int loadIntervalBytes() {
		return PROGRESSIVE_LOAD_INTERVAL_BYTES;
	}

	@Nullable
	CacheDataSource.Factory preloadSource() {
		return cache == null ? null : cacheFactory(cache, ytDashHttp);
	}

	@NonNull
	private DataSource.Factory maybeCache(@NonNull DataSource.Factory upstream) {
		return cache == null ? upstream : cacheFactory(cache, upstream);
	}

	@NonNull
	private static CacheDataSource.Factory cacheFactory(@NonNull SimpleCache cache,
	                                                   @NonNull DataSource.Factory upstream) {
		return new CacheDataSource.Factory()
						.setCache(cache)
						.setUpstreamDataSourceFactory(upstream)
						.setCacheWriteDataSinkFactory(
										new CacheDataSink.Factory()
														.setCache(cache)
														.setFragmentSize(2L * 1024L * 1024L))
						.setCacheReadDataSourceFactory(new FileDataSource.Factory())
						.setCacheKeyFactory(PlayerDataSource::cacheKey)
						.setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
	}

	@NonNull
	static String cacheKey(@NonNull DataSpec spec) {
		if (spec.key != null) return spec.key;
		Uri uri = spec.uri;
		String host = uri.getHost();
		if (host != null && host.endsWith(".googlevideo.com") && uri.isHierarchical()) {
			String id = uri.getQueryParameter("id");
			String itag = uri.getQueryParameter("itag");
			if (id != null && itag != null) {
				String clen = uri.getQueryParameter("clen");
				return "gv:" + id + ":" + itag + ":" + (clen == null ? "" : clen);
			}
		}
		return uri.toString();
	}
}
