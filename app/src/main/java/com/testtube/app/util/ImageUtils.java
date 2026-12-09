package com.testtube.app.util;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.ImageView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;
import androidx.core.content.ContextCompat;

import com.bumptech.glide.Glide;
import com.bumptech.glide.Priority;
import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.RequestManager;
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions;
import com.bumptech.glide.request.FutureTarget;
import com.testtube.app.R;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ImageUtils {
	private static final int THUMB = R.drawable.bg_thumbnail_placeholder;
	private static final int FADE_MS = 120;
	private static final Pattern YTIMG = Pattern.compile(
					"^https?://i\\d?\\.ytimg\\.com/vi/([\\w-]{11})/(\\w+)\\.jpg$");

	private ImageUtils() {
	}

	@Nullable
	public static String webp(@Nullable String url) {
		if (url == null) return null;
		Matcher matcher = YTIMG.matcher(url);
		return matcher.matches()
						? "https://i.ytimg.com/vi_webp/" + matcher.group(1) + "/" + matcher.group(2) + ".webp"
						: null;
	}

	public static void loadThumb(@NonNull ImageView view, @Nullable String url) {
		load(view, url, THUMB);
	}

	public static void showThumb(@NonNull ImageView view) {
		clear(view);
		view.setImageResource(THUMB);
	}

	public static void load(@NonNull ImageView view, @Nullable String url, @DrawableRes int placeholder) {
		if (url == null || url.isBlank()) {
			clear(view);
			view.setImageResource(placeholder);
			return;
		}
		RequestManager glide = glide(view);
		if (glide == null) return;
		request(glide, url, ContextCompat.getDrawable(view.getContext(), placeholder)).into(view);
	}

	public static void loadWithFallback(@NonNull ImageView view, @NonNull String url, @NonNull String fallback) {
		RequestManager glide = glide(view);
		if (glide != null) request(glide, url, null).error(request(glide, fallback, null)).into(view);
	}

	public static void clear(@NonNull ImageView view) {
		RequestManager glide = glide(view);
		if (glide != null) glide.clear(view);
	}

	@Nullable
	private static RequestManager glide(@NonNull View view) {
		Context context = view.getContext();
		while (context instanceof ContextWrapper wrapper) {
			if (context instanceof Activity activity) {
				return activity.isDestroyed() ? null : Glide.with(view);
			}
			context = wrapper.getBaseContext();
		}
		return Glide.with(view);
	}

	public static void prefetch(@NonNull Context context, @Nullable String url) {
		if (url == null || url.isBlank()) return;
		request(Glide.with(context.getApplicationContext()), url, null).priority(Priority.LOW).preload();
	}

	@WorkerThread
	@Nullable
	public static Bitmap squareBitmap(@NonNull Context context, @NonNull String url, int size) {
		RequestManager glide = Glide.with(context.getApplicationContext());
		String smaller = webp(url);
		RequestBuilder<Bitmap> jpeg = glide.asBitmap().load(url).centerCrop();
		RequestBuilder<Bitmap> request = smaller != null ? glide.asBitmap().load(smaller).centerCrop().error(jpeg) : jpeg;
		FutureTarget<Bitmap> target = request.submit(size, size);
		try {
			Bitmap bitmap = target.get();
			return bitmap.copy(bitmap.getConfig() != null ? bitmap.getConfig() : Bitmap.Config.ARGB_8888, false);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		} catch (Exception e) {
			return null;
		} finally {
			glide.clear(target);
		}
	}

	@NonNull
	private static RequestBuilder<Drawable> request(@NonNull RequestManager glide, @NonNull String url,
	                                                @Nullable Drawable placeholder) {
		RequestBuilder<Drawable> jpeg = styled(glide.load(url), placeholder);
		String smaller = webp(url);
		return smaller == null ? jpeg : styled(glide.load(smaller), placeholder).error(jpeg);
	}

	@NonNull
	private static RequestBuilder<Drawable> styled(@NonNull RequestBuilder<Drawable> request,
	                                               @Nullable Drawable placeholder) {
		RequestBuilder<Drawable> out = request.dontTransform()
						.transition(DrawableTransitionOptions.withCrossFade(FADE_MS));
		return placeholder == null ? out : out.placeholder(placeholder).error(placeholder);
	}
}
