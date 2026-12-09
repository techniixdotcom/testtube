package com.testtube.app.util;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public final class Timing {
	private static final String TAG = "TestTubeTiming";
	public static final long OFF = 0L;

	private static volatile boolean enabled;

	private Timing() {
	}

	public static void init(@NonNull Context context) {
		enabled = (context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
	}

	public static long start() {
		return enabled ? SystemClock.elapsedRealtime() : OFF;
	}

	public static void log(@NonNull String what, @Nullable String subject, long start) {
		if (start == OFF || !enabled) return;
		Log.d(TAG, what + (subject != null ? " " + subject : "") + ": "
						+ (SystemClock.elapsedRealtime() - start) + " ms");
	}
}
