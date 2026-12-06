package com.testtube.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CacheBudgetTest {
	private static final long MB = 1024L * 1024L;
	private static final long GB = 1024L * MB;

	@Test
	public void sharesAndVideoFillTheTotalExactly() {
		long total = 400 * MB;
		long video = CacheBudget.videoBytes(total, 0L, 0L, 10 * GB);
		long rest = CacheBudget.share(total, CacheBudget.IMAGE_PERCENT) + CacheBudget.share(total, CacheBudget.HTTP_PERCENT)
						+ CacheBudget.share(total, CacheBudget.WEBVIEW_PERCENT);
		assertTrue(video + rest <= total);
		assertEquals(total * 70 / 100, video);
	}

	@Test
	public void uncoveredBytesComeOutOfVideo() {
		long total = 200 * MB;
		assertEquals(total * 70 / 100 - 30 * MB, CacheBudget.videoBytes(total, 30 * MB, 50 * MB, 10 * GB));
	}

	@Test
	public void videoNeverDropsBelowTheMinimum() {
		assertEquals(CacheBudget.MIN_VIDEO_BYTES, CacheBudget.videoBytes(100 * MB, 500 * MB, 0L, 10 * GB));
	}

	@Test
	public void unlimitedLeavesThePhoneSpaceFree() {
		assertEquals(300 * MB + 5 * GB - CacheBudget.KEEP_FREE_BYTES,
						CacheBudget.videoBytes(CacheBudget.UNLIMITED, 0L, 300 * MB, 5 * GB));
		assertEquals(CacheBudget.MIN_VIDEO_BYTES, CacheBudget.videoBytes(CacheBudget.UNLIMITED, 0L, 0L, 200 * MB));
	}

	@Test
	public void unlimitedHasNoShareLimits() {
		assertEquals(Long.MAX_VALUE, CacheBudget.share(CacheBudget.UNLIMITED, CacheBudget.IMAGE_PERCENT));
		assertEquals(Long.MAX_VALUE, CacheBudget.videoBytes(CacheBudget.UNLIMITED, 0L, Long.MAX_VALUE, Long.MAX_VALUE));
	}
}
