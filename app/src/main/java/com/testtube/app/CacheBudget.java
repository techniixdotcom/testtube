package com.testtube.app;

/**
 * Splits the Cache size setting between the caches so the whole cache stays within it. Pictures,
 * web requests and the WebView get fixed shares; video gets the rest, minus what's in the cache
 * that no limit covers (Android's code cache, leftovers). Plain arithmetic, no Android.
 */
public final class CacheBudget {
	/** {@link AppSettings.CacheSize#totalBytes} for no limit. */
	public static final long UNLIMITED = -1L;
	/** Unlimited still leaves this much of the phone free. */
	public static final long KEEP_FREE_BYTES = 1024L * 1024L * 1024L;
	/** Enough for the playing video to keep buffering however full the rest is. */
	public static final long MIN_VIDEO_BYTES = 16L * 1024L * 1024L;
	static final int IMAGE_PERCENT = 15;
	static final int HTTP_PERCENT = 5;
	static final int WEBVIEW_PERCENT = 10;

	private CacheBudget() {
	}

	/** {@code percent} of {@code totalBytes}; no limit when the total has none. */
	public static long share(long totalBytes, int percent) {
		return totalBytes == UNLIMITED ? Long.MAX_VALUE : totalBytes / 100L * percent;
	}

	/**
	 * Most video the cache may hold.
	 * @param totalBytes     the setting's total, or {@link #UNLIMITED}
	 * @param unmanagedBytes cached bytes no limit covers (code cache, leftovers)
	 * @param videoBytes     video cached now
	 * @param usableBytes    free space on the cache's disk
	 */
	public static long videoBytes(long totalBytes, long unmanagedBytes, long videoBytes, long usableBytes) {
		long limit;
		if (totalBytes == UNLIMITED) {
			long room = saturatedAdd(Math.max(0L, videoBytes), Math.max(0L, usableBytes));
			limit = room == Long.MAX_VALUE ? room : room - KEEP_FREE_BYTES;
		} else {
			long shares = share(totalBytes, IMAGE_PERCENT) + share(totalBytes, HTTP_PERCENT)
							+ share(totalBytes, WEBVIEW_PERCENT);
			limit = totalBytes - shares - Math.max(0L, unmanagedBytes);
		}
		return Math.max(MIN_VIDEO_BYTES, limit);
	}

	private static long saturatedAdd(long a, long b) {
		long sum = a + b;
		return sum < 0L ? Long.MAX_VALUE : sum;
	}
}
