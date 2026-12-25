package com.testtube.app.util;

import android.app.Activity;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.media3.exoplayer.ExoPlayer;

public final class Diagnostics {
	public interface Tools {
		void notice(@NonNull String message);

		void attach(@NonNull Activity activity);

		void watch(@NonNull ExoPlayer player);

		void open(@NonNull Activity activity);

		@StringRes
		int title();

		@StringRes
		int summary();
	}

	private static volatile Tools tools;

	private Diagnostics() {
	}

	public static void install(@NonNull Tools installed) {
		tools = installed;
	}

	@Nullable
	public static Tools tools() {
		return tools;
	}

	public static void notice(@NonNull String message) {
		Tools current = tools;
		if (current != null) current.notice(message);
	}

	public static void attach(@NonNull Activity activity) {
		Tools current = tools;
		if (current != null) current.attach(activity);
	}

	public static void watch(@NonNull ExoPlayer player) {
		Tools current = tools;
		if (current != null) current.watch(player);
	}
}
