package com.testtube.app.extractor;

import androidx.annotation.NonNull;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

/** Runs extractor work off the main thread with the current account's cookies. */
final class AccountTasks {
	@NonNull
	private final DownloaderImpl downloader;
	@NonNull
	private final NativeAuth auth;
	@NonNull
	private final Executor executor;

	AccountTasks(@NonNull DownloaderImpl downloader, @NonNull NativeAuth auth, @NonNull Executor executor) {
		this.downloader = downloader;
		this.auth = auth;
		this.executor = executor;
	}

	boolean isSignedIn() {
		return auth.isSignedIn();
	}

	/** Runs {@code task} on the executor with the current account; fails when signed out if {@code required}. */
	@NonNull
	<T> CompletableFuture<T> submit(boolean required, @NonNull DownloaderImpl.StreamInfoSupplier<T> task) {
		CompletableFuture<T> result = new CompletableFuture<>();
		try {
			executor.execute(() -> {
				try {
					AuthContext context = auth.current(true);
					if (required && !context.loggedIn()) throw new IOException("Not signed in");
					ExtractionSession session = new ExtractionSession(context);
					result.complete(downloader.withExtractionSession(task, session));
				} catch (Throwable error) {
					result.completeExceptionally(error);
				}
			});
		} catch (RuntimeException rejected) {
			result.completeExceptionally(new CompletionException(rejected));
		}
		return result;
	}
}
