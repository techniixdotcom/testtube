package com.testtube.app.ui;

import android.text.format.DateUtils;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.testtube.app.AppGraph;
import com.testtube.app.extractor.VideoLengths;

public final class ThumbnailMarks {
	private static final int FULL = 1000;

	private ThumbnailMarks() {
	}

	public static void length(@NonNull TextView badge, @Nullable String videoId) {
		long seconds = VideoLengths.get().find(videoId);
		badge.setVisibility(seconds > 0 ? View.VISIBLE : View.GONE);
		if (seconds > 0) badge.setText(DateUtils.formatElapsedTime(seconds));
	}

	public static void progress(@NonNull LinearProgressIndicator bar, @Nullable String videoId) {
		long seconds = VideoLengths.get().find(videoId);
		long positionMs = seconds > 0
						? AppGraph.of(bar.getContext()).playerPreferences().getResumePosition(videoId) : 0L;
		if (positionMs <= 0) {
			bar.setVisibility(View.GONE);
			return;
		}
		bar.setProgressCompat((int) Math.min(FULL, positionMs / seconds), false);
		bar.setVisibility(View.VISIBLE);
	}
}
