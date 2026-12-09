package com.testtube.app.external;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.testtube.app.extractor.YoutubeExtractor;

public final class ExternalIds {
	private ExternalIds() {
	}

	@Nullable
	public static String idOf(@Nullable String url) {
		if (url == null) return null;
		if (ExternalSources.handles(url)) return ExternalSources.idOf(url);
		return YoutubeExtractor.getVideoId(url);
	}

	public static boolean isExternal(@Nullable String id) {
		return id != null && id.indexOf(':') > 0;
	}

	public static boolean isExternalUrl(@Nullable String url) {
		return url != null && ExternalSources.handles(url);
	}

	@NonNull
	public static String youtubeUrl(@NonNull String videoId) {
		return "https://www.youtube.com/watch?v=" + videoId;
	}
}
