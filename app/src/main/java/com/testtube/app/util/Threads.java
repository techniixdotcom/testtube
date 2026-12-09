package com.testtube.app.util;

import androidx.annotation.NonNull;

import com.testtube.app.extractor.ExtractionSessionScope;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class Threads {
	private static final long IDLE_SECONDS = 30L;

	private Threads() {
	}

	@NonNull
	public static ExecutorService serial(@NonNull String name) {
		return fixed(name, 1);
	}

	@NonNull
	public static ExecutorService serialLowPriority(@NonNull String name) {
		return idle(new ThreadPoolExecutor(1, 1, IDLE_SECONDS, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
						factory(name, false, Thread.MIN_PRIORITY)));
	}

	@NonNull
	public static ExecutorService fixed(@NonNull String name, int threads) {
		return idle(new ThreadPoolExecutor(threads, threads, IDLE_SECONDS, TimeUnit.SECONDS,
						new LinkedBlockingQueue<>(), factory(name, threads > 1, Thread.NORM_PRIORITY)));
	}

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
			Runnable detached = () -> {
				ExtractionSessionScope.detachCurrentThread();
				task.run();
			};
			Thread thread = new Thread(detached, numbered ? name + "-" + count.incrementAndGet() : name);
			thread.setDaemon(true);
			thread.setPriority(priority);
			return thread;
		};
	}
}
