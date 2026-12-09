package com.testtube.app.downloader.core.impl;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.tencent.mmkv.MMKV;
import com.testtube.app.downloader.core.ProgressCallback;
import com.testtube.app.downloader.core.StreamDownloader;
import com.testtube.app.util.Threads;

import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.util.BitSet;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

public class StreamDownloaderImpl implements StreamDownloader {
	private static final long CHUNK_BYTES = 512L * 1024L;
	private static final int MAX_CHUNKS = 128;
	private static final int MAX_THREADS = 8;
	private static final int CHUNK_ATTEMPTS = 3;
	private static final long RETRY_PAUSE_MS = 1_000L;
	private static final int BUFFER_BYTES = 8192;
	private static final String[] STORED_RESUME_PREFIXES = {"dl_", "dl2_"};

	private final OkHttpClient client;
	private final ExecutorService executor;
	private final Map<String, TaskContext> tasks = new ConcurrentHashMap<>();

	public StreamDownloaderImpl(OkHttpClient client, MMKV mmkv) {
		this.client = client.newBuilder()
						.cache(null)
						.dispatcher(createDispatcher())
						.callTimeout(0L, TimeUnit.MILLISECONDS)
						.connectTimeout(20L, TimeUnit.SECONDS)
						.writeTimeout(30L, TimeUnit.SECONDS)
						.readTimeout(60L, TimeUnit.SECONDS)
						.build();
		this.executor = Threads.fixed("dl-node", MAX_THREADS);
		this.executor.execute(() -> removeStoredResumeData(mmkv));
	}

	private static void removeStoredResumeData(@NonNull MMKV mmkv) {
		String[] keys = mmkv.allKeys();
		if (keys == null) return;
		for (String key : keys) {
			for (String prefix : STORED_RESUME_PREFIXES) {
				if (key.startsWith(prefix)) mmkv.removeValueForKey(key);
			}
		}
	}

	private static Dispatcher createDispatcher() {
		Dispatcher dispatcher = new Dispatcher();
		dispatcher.setMaxRequests(24);
		dispatcher.setMaxRequestsPerHost(12);
		return dispatcher;
	}

	@NonNull
	private static Request.Builder streamRequest(@NonNull String url) {
		Request.Builder builder = new Request.Builder().url(url).header("Cache-Control", "no-store");
		if (YoutubeParsingHelper.isVisionOsStreamingUrl(url)) {
			builder.header("User-Agent", YoutubeParsingHelper.getVisionOsUserAgent(null));
		}
		return builder;
	}

	@NonNull
	private static String keyOf(@NonNull File out) {
		return out.getAbsolutePath();
	}

	// ---- Control --------------------------------------------------------------------------------
	@Override
	public CompletableFuture<File> download(@NonNull String url, @NonNull File out, @Nullable ProgressCallback callback, int threads) {
		TaskContext task = new TaskContext(url, out, Math.max(1, Math.min(MAX_THREADS, threads)), callback);
		TaskContext replaced = tasks.put(keyOf(out), task);
		if (replaced != null) replaced.cancelled.set(true);
		start(task);
		return task.future;
	}

	@Override
	public void pause(@NonNull File out) {
		TaskContext task = tasks.get(keyOf(out));
		if (task != null) task.paused.set(true);
	}

	@Override
	public void resume(@NonNull File out) {
		TaskContext task = tasks.get(keyOf(out));
		if (task != null && task.paused.compareAndSet(true, false)) start(task);
	}

	@Override
	public void cancel(@NonNull File out) {
		TaskContext task = tasks.remove(keyOf(out));
		if (task == null) return;
		task.cancelled.set(true);
		task.future.cancel(true);
	}

	private void start(@NonNull TaskContext task) {
		int run = task.run.incrementAndGet();
		Thread thread = new Thread(() -> runTask(task, run), "testtube-download");
		thread.setDaemon(true);
		thread.start();
	}

	// ---- One run --------------------------------------------------------------------------------
	private void runTask(@NonNull TaskContext task, int run) {
		try {
			Layout layout = task.layout;
			if (layout == null) {
				layout = probe(task.url);
				task.layout = layout;
			}
			if (task.stopped(run)) return;
			try (RandomAccessFile file = new RandomAccessFile(task.out, "rw")) {
				long wanted = Math.max(0L, layout.total);
				if (file.length() != wanted || !layout.ranged) {
					file.setLength(wanted);
					task.forgetChunks();
				}
				downloadPending(task, run, layout, file);
			}
			if (task.stopped(run) || !tasks.remove(keyOf(task.out), task)) return;
			task.future.complete(task.out);
		} catch (Exception e) {
			if (!task.stopped(run) && tasks.remove(keyOf(task.out), task)) task.future.completeExceptionally(e);
		} finally {
			if (task.cancelled.get() && !tasks.containsKey(keyOf(task.out)) && !task.out.delete() && task.out.exists()) {
				task.out.deleteOnExit();
			}
		}
	}

	@NonNull
	private Layout probe(@NonNull String url) throws IOException {
		try (Response head = client.newCall(streamRequest(url).head().build()).execute()) {
			if (!head.isSuccessful()) throw new IOException("HEAD " + head.code());
			long total = contentLength(head.header("Content-Length"));
			boolean ranged = total > 0 && (head.code() == HttpURLConnection.HTTP_PARTIAL
							|| "bytes".equalsIgnoreCase(head.header("Accept-Ranges")));
			int chunks = ranged ? (int) Math.max(1L, Math.min(MAX_CHUNKS, total / CHUNK_BYTES)) : 1;
			return new Layout(total, ranged, chunks, total > 0 ? total / chunks : 0L);
		}
	}

	private static long contentLength(@Nullable String header) {
		if (header == null) return -1L;
		try {
			return Long.parseLong(header.trim());
		} catch (NumberFormatException e) {
			return -1L;
		}
	}

	private void downloadPending(@NonNull TaskContext task, int run, @NonNull Layout layout,
	                             @NonNull RandomAccessFile file) throws Exception {
		ConcurrentLinkedQueue<Integer> pending = new ConcurrentLinkedQueue<>();
		AtomicLong downloaded = new AtomicLong();
		synchronized (task.lock) {
			for (int index = 0; index < layout.chunks; index++) {
				if (task.done.get(index)) downloaded.addAndGet(layout.length(index));
				else pending.add(index);
			}
		}
		reportProgress(task, downloaded.get(), layout.total);
		if (pending.isEmpty()) return;

		AtomicReference<Exception> failure = new AtomicReference<>();
		BooleanSupplier halted = () -> failure.get() != null || task.stopped(run);
		CompletableFuture<?>[] workers = new CompletableFuture<?>[Math.min(task.threads, pending.size())];
		for (int worker = 0; worker < workers.length; worker++) {
			workers[worker] = CompletableFuture.runAsync(() -> {
				Integer next;
				while (!halted.getAsBoolean() && (next = pending.poll()) != null) {
					try {
						downloadChunk(task, halted, layout, next, file, downloaded);
					} catch (IOException | RuntimeException e) {
						failure.compareAndSet(null, e);
					}
				}
			}, executor);
		}
		CompletableFuture.allOf(workers).join();
		Exception failed = failure.get();
		if (failed != null) throw failed;
	}

	private void downloadChunk(@NonNull TaskContext task, @NonNull BooleanSupplier halted, @NonNull Layout layout,
	                           int index, @NonNull RandomAccessFile file, @NonNull AtomicLong downloaded)
					throws IOException {
		IOException last = null;
		for (int attempt = 0; attempt < CHUNK_ATTEMPTS; attempt++) {
			if (halted.getAsBoolean()) return;
			if (attempt > 0) pauseBeforeRetry();
			long written = 0L;
			try {
				written = fetchChunk(task, halted, layout, index, file, downloaded);
				if (halted.getAsBoolean()) return;
				if (layout.total > 0 && written != layout.length(index)) {
					throw new IOException("chunk " + index + " ended after " + written + " bytes");
				}
				synchronized (task.lock) {
					task.done.set(index);
				}
				return;
			} catch (IOException e) {
				downloaded.addAndGet(-written);
				last = e;
			}
		}
		if (last != null && !halted.getAsBoolean()) throw last;
	}

	private long fetchChunk(@NonNull TaskContext task, @NonNull BooleanSupplier halted, @NonNull Layout layout,
	                        int index, @NonNull RandomAccessFile file, @NonNull AtomicLong downloaded)
					throws IOException {
		long start = layout.start(index);
		Request.Builder request = streamRequest(task.url);
		if (layout.ranged) request.header("Range", "bytes=" + start + "-" + layout.end(index));
		long written = 0L;
		try (Response response = client.newCall(request.build()).execute()) {
			boolean accepted = layout.ranged ? response.code() == HttpURLConnection.HTTP_PARTIAL : response.isSuccessful();
			if (!accepted) throw new IOException("GET " + response.code());
			try (InputStream body = response.body().byteStream()) {
				if (layout.total <= 0) {
					synchronized (task.lock) {
						file.setLength(0L);
					}
				}
				byte[] buffer = new byte[BUFFER_BYTES];
				int read;
				while ((read = body.read(buffer)) != -1) {
					if (halted.getAsBoolean()) return written;
					if (layout.total > 0 && written + read > layout.length(index)) {
						throw new IOException("chunk " + index + " is longer than asked for");
					}
					synchronized (task.lock) {
						file.seek(start + written);
						file.write(buffer, 0, read);
					}
					written += read;
					reportProgress(task, downloaded.addAndGet(read), layout.total);
				}
			}
		} catch (IOException e) {
			downloaded.addAndGet(-written);
			throw e;
		}
		return written;
	}

	private static void pauseBeforeRetry() throws InterruptedIOException {
		try {
			Thread.sleep(RETRY_PAUSE_MS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new InterruptedIOException("download interrupted");
		}
	}

	private static void reportProgress(@NonNull TaskContext task, long downloaded, long total) {
		if (task.callback == null || total <= 0) return;
		int progress = (int) Math.min(99L, Math.max(0L, downloaded) * 100L / total);
		synchronized (task.progressLock) {
			if (progress <= task.lastProgress) return;
			task.lastProgress = progress;
			task.callback.onProgress(progress);
		}
	}

	private record Layout(long total, boolean ranged, int chunks, long chunkSize) {
		long start(int index) {
			return index * chunkSize;
		}

		long end(int index) {
			return index == chunks - 1 ? total - 1 : start(index) + chunkSize - 1;
		}

		long length(int index) {
			return total > 0 ? end(index) - start(index) + 1 : 0L;
		}
	}

	private static final class TaskContext {
		final String url;
		final File out;
		final int threads;
		@Nullable
		final ProgressCallback callback;
		final CompletableFuture<File> future = new CompletableFuture<>();
		final Object lock = new Object();
		final Object progressLock = new Object();
		final BitSet done = new BitSet();
		final AtomicBoolean paused = new AtomicBoolean();
		final AtomicBoolean cancelled = new AtomicBoolean();
		final AtomicInteger run = new AtomicInteger();
		@Nullable
		volatile Layout layout;
		int lastProgress = -1;

		TaskContext(@NonNull String url, @NonNull File out, int threads, @Nullable ProgressCallback callback) {
			this.url = url;
			this.out = out;
			this.threads = threads;
			this.callback = callback;
		}

		boolean stopped(int run) {
			return paused.get() || cancelled.get() || future.isCancelled() || this.run.get() != run;
		}

		void forgetChunks() {
			synchronized (lock) {
				done.clear();
			}
		}
	}
}
