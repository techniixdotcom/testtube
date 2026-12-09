package com.testtube.app.downloader.core;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.concurrent.CompletableFuture;

public interface StreamDownloader {
	CompletableFuture<File> download(@NonNull String url, @NonNull File output, @Nullable ProgressCallback callback, int threads);

	void pause(@NonNull File output);

	void resume(@NonNull File output);

	void cancel(@NonNull File output);
}
