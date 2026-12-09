package com.testtube.app.player.controller.gesture;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import com.testtube.app.R;

public final class GestureAction {
	private GestureAction() {
	}

	public enum Vertical {
		BRIGHTNESS(R.string.gesture_brightness),
		VOLUME(R.string.gesture_volume),
		MINIMIZE(R.string.gesture_minimize),
		NONE(R.string.gesture_none);

		@StringRes
		public final int label;

		Vertical(@StringRes int label) {
			this.label = label;
		}
	}

	public enum Horizontal {
		SEEK(R.string.gesture_seek),
		NONE(R.string.gesture_none);

		@StringRes
		public final int label;

		Horizontal(@StringRes int label) {
			this.label = label;
		}
	}

	public enum DoubleTap {
		SKIP(R.string.gesture_double_tap_skip),
		PLAY_PAUSE(R.string.gesture_play_pause),
		NONE(R.string.gesture_none);

		@StringRes
		public final int label;

		DoubleTap(@StringRes int label) {
			this.label = label;
		}
	}

	@NonNull
	public static <E extends Enum<E>> E parse(@NonNull Class<E> type, String name, @NonNull E fallback) {
		if (name == null) return fallback;
		try {
			return Enum.valueOf(type, name);
		} catch (IllegalArgumentException e) {
			return fallback;
		}
	}
}
