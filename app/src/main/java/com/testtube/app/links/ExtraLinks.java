package com.testtube.app.links;

import android.app.Activity;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.util.UnstableApi;

import com.testtube.app.sites.SiteSources;
import com.testtube.app.sites.SoundCloudOpener;
import com.testtube.app.sites.SpotifyOpener;

/**
 * Links from other sites TestTube opens: Spotify (played from YouTube), Facebook and SoundCloud
 * (played in the player).
 */
@UnstableApi
public final class ExtraLinks {
	private ExtraLinks() {
	}

	/** The link is one of these sites' (not YouTube's). */
	public static boolean isSupported(@Nullable String url) {
		return url != null && (SiteSources.handles(url) || SoundCloudOpener.isSupported(url)
						|| SpotifyOpener.isSupported(url));
	}

	/** Opens a link {@link #isSupported} accepted. */
	@MainThread
	public static void open(@NonNull Activity activity, @NonNull String url, @NonNull LinkTarget target) {
		if (SiteSources.handles(url)) {
			// Facebook video or SoundCloud track: straight into the player
			target.playUrl(url);
		} else if (SoundCloudOpener.isSupported(url)) {
			SoundCloudOpener.open(activity, url, target);
		} else if (SpotifyOpener.isSupported(url)) {
			SpotifyOpener.open(activity, url, target);
		}
	}
}
