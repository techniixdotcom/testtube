package com.testtube.app.links;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public interface LinkTarget {
	@MainThread
	void playVideo(@NonNull String videoId);

	@MainThread
	void queueVideo(@NonNull String videoId, @NonNull String title, @Nullable String author,
	                @Nullable String thumbnailUrl);

	@MainThread
	void playUrl(@NonNull String url);

	@MainThread
	void queueUrl(@NonNull String id, @NonNull String url, @NonNull String title, @Nullable String author,
	              @Nullable String thumbnailUrl);

	@MainThread
	void search(@NonNull String query);

	@MainThread
	boolean isAlive();
}
