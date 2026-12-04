package com.testtube.app.ui.feed;

import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.view.View;

import androidx.annotation.NonNull;

import java.util.function.LongConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Times in a comment (12:23, 08:50, 1:02:03) as links that jump the video there, like on YouTube. */
final class CommentTimestamps {
	/** h:mm:ss or m:ss / mm:ss, not part of a longer number or time ("1:2:3:4", "10:300"). */
	private static final Pattern TIME = Pattern.compile("(?<![\\d:])(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})(?![\\d:])");

	private CommentTimestamps() {
	}

	/**
	 * @param durationMs the video's length; times past it stay plain text. 0 or less if unknown.
	 * @return the text itself if it has no times
	 */
	@NonNull
	static CharSequence link(@NonNull String text, long durationMs, @NonNull LongConsumer seek) {
		Matcher matcher = TIME.matcher(text);
		SpannableString linked = null;
		while (matcher.find()) {
			long positionMs = positionMs(matcher);
			if (positionMs < 0L || (durationMs > 0L && positionMs > durationMs)) continue;
			if (linked == null) linked = new SpannableString(text);
			linked.setSpan(new TimeSpan(positionMs, seek), matcher.start(), matcher.end(),
							Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
		}
		return linked != null ? linked : text;
	}

	/** @return -1 if it isn't a valid time (60 seconds, or 60 minutes after hours) */
	private static long positionMs(@NonNull Matcher matcher) {
		String hoursText = matcher.group(1);
		int minutes = Integer.parseInt(matcher.group(2));
		int seconds = Integer.parseInt(matcher.group(3));
		if (seconds >= 60 || (hoursText != null && minutes >= 60)) return -1L;
		long hours = hoursText != null ? Integer.parseInt(hoursText) : 0L;
		return ((hours * 60L + minutes) * 60L + seconds) * 1000L;
	}

	/** In the theme's link colour, not underlined, like YouTube. */
	private static final class TimeSpan extends ClickableSpan {
		private final long positionMs;
		@NonNull
		private final LongConsumer seek;

		TimeSpan(long positionMs, @NonNull LongConsumer seek) {
			this.positionMs = positionMs;
			this.seek = seek;
		}

		@Override
		public void onClick(@NonNull View widget) {
			seek.accept(positionMs);
		}

		@Override
		public void updateDrawState(@NonNull TextPaint paint) {
			paint.setColor(paint.linkColor);
			paint.setUnderlineText(false);
		}
	}
}
