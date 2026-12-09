package com.testtube.app;

import android.app.ActivityManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.util.UnstableApi;

import java.util.concurrent.atomic.AtomicBoolean;

@UnstableApi
public final class QuitReceiver extends BroadcastReceiver {
	static final String ACTION_QUIT = "com.testtube.app.action.QUIT";
	private static final String ACTION_DISMISSED = "com.testtube.app.action.NOTIFICATION_DISMISSED";
	private static final int REQUEST_QUIT = 102;
	private static final int REQUEST_DISMISSED = 103;
	private static final long MAX_CLEAR_WAIT_MS = 8_000L;

	@Nullable
	private static Runnable closeScreens;

	@Override
	public void onReceive(@NonNull Context context, @NonNull Intent intent) {
		String action = intent.getAction();
		boolean clearCache;
		if (ACTION_QUIT.equals(action)) {
			clearCache = true;
		} else if (ACTION_DISMISSED.equals(action)) {
			clearCache = AppSettings.clearCacheOnExit();
		} else {
			return;
		}
		PendingResult pending = goAsync();
		AtomicBoolean finished = new AtomicBoolean();
		Handler handler = new Handler(Looper.getMainLooper());
		Runnable finish = () -> {
			if (finished.compareAndSet(false, true)) pending.finish();
		};
		handler.postDelayed(finish, MAX_CLEAR_WAIT_MS);
		exit(context, clearCache, () -> {
			handler.removeCallbacks(finish);
			finish.run();
		});
	}

	@NonNull
	static PendingIntent pendingIntent(@NonNull Context context) {
		return broadcast(context, ACTION_QUIT, REQUEST_QUIT);
	}

	@NonNull
	static PendingIntent dismissIntent(@NonNull Context context) {
		return broadcast(context, ACTION_DISMISSED, REQUEST_DISMISSED);
	}

	@NonNull
	private static PendingIntent broadcast(@NonNull Context context, @NonNull String action, int requestCode) {
		Intent intent = new Intent(context, QuitReceiver.class).setAction(action);
		return PendingIntent.getBroadcast(context, requestCode, intent,
						PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
	}

	@MainThread
	public static void setCloseScreens(@NonNull Runnable close) {
		closeScreens = close;
	}

	@MainThread
	public static void clearCloseScreens(@NonNull Runnable close) {
		if (closeScreens == close) closeScreens = null;
	}

	@MainThread
	static void quit(@NonNull Context context) {
		exit(context, true, null);
	}

	@MainThread
	static void exit(@NonNull Context context, boolean clearCache, @Nullable Runnable done) {
		Context app = context.getApplicationContext();
		Runnable close = closeScreens;
		if (close != null) {
			close.run();
		} else {
			app.stopService(new Intent(app, PlaybackService.class));
		}
		removeFromRecents(app);
		if (!clearCache) {
			if (done != null) done.run();
			return;
		}
		AppGraph.of(app).clearCachesOnExit(done);
	}

	private static void removeFromRecents(@NonNull Context app) {
		ActivityManager activities = app.getSystemService(ActivityManager.class);
		if (activities == null) return;
		for (ActivityManager.AppTask task : activities.getAppTasks()) {
			try {
				task.finishAndRemoveTask();
			} catch (RuntimeException alreadyGone) {
			}
		}
	}
}
