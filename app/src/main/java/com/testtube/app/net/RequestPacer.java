package com.testtube.app.net;

import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.concurrent.Callable;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;

public final class RequestPacer {
	private static final String TAG = "RequestPacer";
	private static final int MAX_PARALLEL = 6;
	private static final int MAX_PARALLEL_BACKGROUND = 3;
	private static final double BUCKET_SIZE = 10;
	private static final double REFILL_PER_SECOND = 4;
	private static final double FOREGROUND_RESERVE = 3;
	private static final long BACKGROUND_GAP_MIN_MS = 60;
	private static final long BACKGROUND_GAP_MAX_MS = 260;
	private static final long FOREGROUND_MAX_WAIT_MS = 4_000;
	private static final long BACKGROUND_MAX_WAIT_MS = 30_000;
	private static final long FIRST_PAUSE_MS = 5_000;
	private static final long MAX_PAUSE_MS = 120_000;
	private static final int MAX_STRIKES = 8;
	private static final long CALM_AFTER_MS = 5 * 60_000;
	private static final long POLL_MS = 50;

	private static final ThreadLocal<Boolean> BACKGROUND = ThreadLocal.withInitial(() -> false);
	private static final Object LOCK = new Object();
	private static double tokens = BUCKET_SIZE;
	private static long refilledAt = SystemClock.elapsedRealtime();
	private static int running;
	private static int runningBackground;
	private static long pausedUntil;
	private static long lastTroubleAt;
	private static int strikes;

	private RequestPacer() {
	}

	public static final class PausedException extends IOException {
		PausedException(long remainingMs) {
			super("YouTube asked for a pause; " + remainingMs + " ms left");
		}
	}

	@FunctionalInterface
	public interface IoCallable<T> {
		T call() throws Exception;
	}

	public static <T> T background(@NonNull IoCallable<T> work) throws Exception {
		boolean previous = BACKGROUND.get();
		BACKGROUND.set(true);
		try {
			return work.call();
		} finally {
			BACKGROUND.set(previous);
		}
	}

	@NonNull
	public static <T> Callable<T> inBackground(@NonNull IoCallable<T> work) {
		return () -> background(work);
	}

	public static boolean isBackground() {
		return BACKGROUND.get();
	}

	public static final class Slot implements AutoCloseable {
		private final boolean background;
		private boolean closed;

		private Slot(boolean background) {
			this.background = background;
		}

		@Override
		public void close() {
			synchronized (LOCK) {
				if (closed) return;
				closed = true;
				running--;
				if (background) runningBackground--;
				LOCK.notifyAll();
			}
		}
	}

	@NonNull
	public static Slot acquire(@Nullable BooleanSupplier cancelled, boolean backgroundWork) throws IOException {
		boolean background = backgroundWork || BACKGROUND.get();
		if (Looper.myLooper() == Looper.getMainLooper()) return claim(background);
		if (background) sleep(randomBetween(BACKGROUND_GAP_MIN_MS, BACKGROUND_GAP_MAX_MS), cancelled);
		long foregroundDeadline = SystemClock.elapsedRealtime() + FOREGROUND_MAX_WAIT_MS;
		while (true) {
			if (cancelled != null && cancelled.getAsBoolean()) {
				throw new InterruptedIOException("Request canceled while waiting");
			}
			long waitMs;
			synchronized (LOCK) {
				long now = SystemClock.elapsedRealtime();
				refill(now);
				long pause = pausedUntil - now;
				if (pause > BACKGROUND_MAX_WAIT_MS && background) throw new PausedException(pause);
				boolean pauseOver = pause <= 0 || (!background && now >= foregroundDeadline);
				boolean hasRoom = running < MAX_PARALLEL
								&& (!background || runningBackground < MAX_PARALLEL_BACKGROUND);
				double needed = background ? FOREGROUND_RESERVE + 1 : 1;
				if (pauseOver && hasRoom && tokens >= needed) {
					tokens -= 1;
					return claim(background);
				}
				if (!pauseOver) {
					waitMs = background ? pause : Math.min(pause, foregroundDeadline - now);
				} else if (tokens < needed) {
					waitMs = (long) Math.ceil((needed - tokens) / REFILL_PER_SECOND * 1000);
				} else {
					try {
						LOCK.wait(POLL_MS * 2);
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
						throw new InterruptedIOException("Interrupted while waiting to send a request");
					}
					continue;
				}
			}
			sleep(Math.max(POLL_MS / 2, Math.min(waitMs, 500)), cancelled);
		}
	}

	public static void onSlowDown(long retryAfterMs) {
		synchronized (LOCK) {
			long now = SystemClock.elapsedRealtime();
			if (now - lastTroubleAt > CALM_AFTER_MS) strikes = 0;
			lastTroubleAt = now;
			long pause = Math.min(MAX_PAUSE_MS, FIRST_PAUSE_MS * (long) Math.pow(3, strikes));
			strikes = Math.min(strikes + 1, MAX_STRIKES);
			pause = Math.max(retryAfterMs, (long) (pause * (0.8 + 0.4 * ThreadLocalRandom.current().nextDouble())));
			pausedUntil = Math.max(pausedUntil, now + pause);
			tokens = 0;
			Log.i(TAG, "pausing YouTube requests for " + pause + " ms");
		}
	}

	public static long pauseRemainingMs() {
		synchronized (LOCK) {
			return Math.max(0L, pausedUntil - SystemClock.elapsedRealtime());
		}
	}

	@NonNull
	private static Slot claim(boolean background) {
		synchronized (LOCK) {
			running++;
			if (background) runningBackground++;
		}
		return new Slot(background);
	}

	private static void refill(long now) {
		tokens = Math.min(BUCKET_SIZE, tokens + (now - refilledAt) / 1000.0 * REFILL_PER_SECOND);
		refilledAt = now;
	}

	private static long randomBetween(long min, long max) {
		return ThreadLocalRandom.current().nextLong(min, max + 1);
	}

	private static void sleep(long ms, @Nullable BooleanSupplier cancelled) throws InterruptedIOException {
		long until = SystemClock.elapsedRealtime() + ms;
		try {
			while (true) {
				if (cancelled != null && cancelled.getAsBoolean()) {
					throw new InterruptedIOException("Request canceled while waiting");
				}
				long left = until - SystemClock.elapsedRealtime();
				if (left <= 0) return;
				Thread.sleep(Math.min(left, POLL_MS * 2));
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new InterruptedIOException("Interrupted while waiting to send a request");
		}
	}
}
