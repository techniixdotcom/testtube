package com.testtube.app.external;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

public final class ExternalException extends Exception {
	@StringRes
	public final int message;
	@Nullable
	public final String youtubeVideoId;

	public ExternalException(@StringRes int message, @NonNull String detail) {
		this(message, detail, null);
	}

	public ExternalException(@StringRes int message, @NonNull String detail, @Nullable String youtubeVideoId) {
		super(detail);
		this.message = message;
		this.youtubeVideoId = youtubeVideoId;
	}
}
