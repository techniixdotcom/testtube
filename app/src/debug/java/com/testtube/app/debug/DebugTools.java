package com.testtube.app.debug;

import android.app.Activity;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.util.EventLogger;

import com.testtube.app.R;
import com.testtube.app.util.Diagnostics;

public final class DebugTools extends ContentProvider implements Diagnostics.Tools {
	@Override
	public boolean onCreate() {
		Context context = getContext();
		if (context == null) return false;
		DebugLog.start(context);
		Diagnostics.install(this);
		return true;
	}

	@Override
	public void notice(@NonNull String message) {
		DebugLog.notice(message);
	}

	@Override
	public void attach(@NonNull Activity activity) {
		DebugLed.attach(activity);
	}

	@Override
	public void watch(@NonNull ExoPlayer player) {
		player.addAnalyticsListener(new EventLogger());
	}

	@Override
	public void open(@NonNull Activity activity) {
		DebugLogDialog.show(activity);
	}

	@Override
	public int title() {
		return R.string.setting_debug_log;
	}

	@Override
	public int summary() {
		return R.string.setting_debug_log_summary;
	}

	@Nullable
	@Override
	public Cursor query(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection,
					@Nullable String[] selectionArgs, @Nullable String sortOrder) {
		return null;
	}

	@Nullable
	@Override
	public String getType(@NonNull Uri uri) {
		return null;
	}

	@Nullable
	@Override
	public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) {
		return null;
	}

	@Override
	public int delete(@NonNull Uri uri, @Nullable String selection, @Nullable String[] selectionArgs) {
		return 0;
	}

	@Override
	public int update(@NonNull Uri uri, @Nullable ContentValues values, @Nullable String selection,
					@Nullable String[] selectionArgs) {
		return 0;
	}
}
