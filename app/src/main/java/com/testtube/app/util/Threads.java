package com.testtube.app.util;

import androidx.annotation.NonNull;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Background thread pools. Threads are named (shows up in traces and crash logs), daemon, and
 * exit after a short idle time instead of sitting around for the whole session.
 */
public final class Threads {
	private static final long IDLE_SECONDS = 30L;

	private Threads() {
	}

	/** One thread, tasks run one after another in the order given. */
	@NonNull
	public static ExecutorService serial(@NonNull String name) {
		return fixed(name, 1);
	}

	/** One low-priority thread for work nobody waits on, in order. */
	@NonNull
	public static ExecutorService serialLowPriority(@NonNull String name) {
		return idle(new ThreadPoolExecutor(1, 1, IDLE_SECONDS, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
						factory(name, false, Thread.MIN_PRIORITY)));
	}

	/** Up to {@code threads} at once, the rest wait in order. */
	@NonNull
	public static ExecutorService fixed(@NonNull String name, int threads) {
		return idle(new ThreadPoolExecutor(threads, threads, IDLE_SECONDS, TimeUnit.SECONDS,
						new LinkedBlockingQueue<>(), factory(name, threads > 1, Thread.NORM_PRIORITY)));
	}

	/**
	 * Up to {@code threads} at once, newest task first: for lookups behind list rows, where the rows
	 * on screen right now asked last.
	 */
	@NonNull
	public static ExecutorService newestFirst(@NonNull String name, int threads) {
		return idle(new ThreadPoolExecutor(threads, threads, IDLE_SECONDS, TimeUnit.SECONDS,
						new LinkedBlockingDeque<>() {
							@Override
							public boolean offer(Runnable task) {
								return offerFirst(task);
							}
						},
						factory(name, true, Thread.NORM_PRIORITY)));
	}

	/** A thread per waiting task; for work that mostly waits and is limited elsewhere. */
	@NonNull
	public static ExecutorService unbounded(@NonNull String name) {
		return new ThreadPoolExecutor(0, Integer.MAX_VALUE, IDLE_SECONDS, TimeUnit.SECONDS, new SynchronousQueue<>(),
						factory(name, true, Thread.NORM_PRIORITY));
	}

	@NonNull
	private static ThreadPoolExecutor idle(@NonNull ThreadPoolExecutor pool) {
		pool.allowCoreThreadTimeOut(true);
		return pool;
	}

	@NonNull
	private static ThreadFactory factory(@NonNull String name, boolean numbered, int priority) {
		AtomicInteger count = new AtomicInteger();
		return task -> {
			Thread thread = new Thread(task, numbered ? name + "-" + count.incrementAndGet() : name);
			thread.setDaemon(true);
			thread.setPriority(priority);
			return thread;
		};
	}
}
