package com.testtube.app;

public final class CacheBudget {
	public static final long UNLIMITED = -1L;
	public static final long KEEP_FREE_BYTES = 1024L * 1024L * 1024L;
	public static final long MIN_VIDEO_BYTES = 16L * 1024L * 1024L;
	static final int IMAGE_PERCENT = 15;
	static final int HTTP_PERCENT = 5;
	static final int WEBVIEW_PERCENT = 10;

	private CacheBudget() {
	}

	public static long share(long totalBytes, int percent) {
		return totalBytes == UNLIMITED ? Long.MAX_VALUE : totalBytes / 100L * percent;
	}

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
