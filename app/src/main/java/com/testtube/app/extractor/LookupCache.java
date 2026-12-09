package com.testtube.app.extractor;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.tencent.mmkv.MMKV;
import com.testtube.app.util.Threads;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public abstract class LookupCache<V> {
	private static final long RETRY_MS = TimeUnit.MINUTES.toMillis(10);
	private static final int MAX_IN_MEMORY = 4096;
	private static final int LOOKUP_THREADS = 2;

	public interface Loader<V> {
		@Nullable
		V load(@NonNull String request) throws Exception;
	}

	public interface Listener {
		@MainThread
		void onKnown(@NonNull String key);
	}

	private record Cached<V>(@Nullable V value, long time) {
	}

	@NonNull
	private final String tag;
	@NonNull
	private final String storeId;
	private final int maxStored;
	private final long staleMs;
	private final int maxLookupsPerRun;
	private final boolean keepsMissing;
	@NonNull
	private final Cached<V> missing = new Cached<>(null, 0L);
	@NonNull
	private final Handler main = new Handler(Looper.getMainLooper());
	@NonNull
	private final Map<String, Cached<V>> memory = new ConcurrentHashMap<>();
	@NonNull
	private final Set<String> inFlight = ConcurrentHashMap.newKeySet();
	@NonNull
	private final Map<String, Long> failed = new ConcurrentHashMap<>();
	@NonNull
	private final Set<Listener> listeners = Collections.newSetFromMap(new WeakHashMap<>());
	@NonNull
	private final AtomicInteger lookups = new AtomicInteger();
	@NonNull
	private final ExecutorService pool;
	@Nullable
	private volatile Loader<V> loader;
	@Nullable
	private MMKV store;
	private boolean storeFailed;

	LookupCache(@NonNull String tag, @NonNull String storeId, int maxStored, long staleMs, int maxLookupsPerRun,
	            boolean keepsMissing) {
		this.tag = tag;
		this.storeId = storeId;
		this.maxStored = maxStored;
		this.staleMs = staleMs;
		this.maxLookupsPerRun = maxLookupsPerRun;
		this.keepsMissing = keepsMissing;
		pool = Threads.newestFirst(storeId + "-lookup", LOOKUP_THREADS);
	}

	@Nullable
	abstract String keyOf(@NonNull String request);

	@Nullable
	abstract V clean(@Nullable V value);

	@NonNull
	abstract String encode(@NonNull V value);

	@Nullable
	abstract V decode(@NonNull String stored);

	public final void setLoader(@Nullable Loader<V> loader) {
		this.loader = loader;
	}

	@MainThread
	public final void addListener(@NonNull Listener listener) {
		listeners.add(listener);
	}

	@MainThread
	public final void removeListener(@NonNull Listener listener) {
		listeners.remove(listener);
	}

	@Nullable
	final V findFor(@Nullable String request) {
		String key = request != null ? keyOf(request) : null;
		if (key == null) return null;
		Cached<V> cached = cached(key);
		return cached != null ? cached.value() : null;
	}

	final void rememberFor(@Nullable String request, @Nullable V value) {
		String key = request != null ? keyOf(request) : null;
		V kept = clean(value);
		if (key != null && kept != null) save(key, kept);
	}

	public final void request(@Nullable String request) {
		Loader<V> current = loader;
		String key = request != null ? keyOf(request) : null;
		if (current == null || key == null) return;
		long now = System.currentTimeMillis();
		if (isFresh(cached(key), now)) return;
		Long failedAt = failed.get(key);
		if (failedAt != null && now - failedAt < RETRY_MS) return;
		if (lookups.get() >= maxLookupsPerRun || !inFlight.add(key)) return;
		try {
			pool.execute(() -> lookup(current, key, request));
		} catch (RejectedExecutionException e) {
			inFlight.remove(key);
		}
	}

	private void lookup(@NonNull Loader<V> current, @NonNull String key, @NonNull String request) {
		try {
			if (isFresh(cached(key), System.currentTimeMillis())) return;
			if (lookups.incrementAndGet() > maxLookupsPerRun) return;
			V value = clean(current.load(request));
			if (value == null && !keepsMissing) {
				failed.put(key, System.currentTimeMillis());
				return;
			}
			failed.remove(key);
			save(key, value);
		} catch (Exception e) {
			failed.put(key, System.currentTimeMillis());
			Log.w(tag, "lookup failed", e);
		} finally {
			inFlight.remove(key);
		}
	}

	private boolean isFresh(@Nullable Cached<V> cached, long now) {
		return cached != null && now - cached.time() < staleMs;
	}

	private void save(@NonNull String key, @Nullable V value) {
		long now = System.currentTimeMillis();
		Cached<V> previous = cached(key);
		boolean changed = previous == null || !Objects.equals(value, previous.value());
		if (!changed && now - previous.time() < staleMs / 2) return;
		memory.put(key, new Cached<>(value, now));
		MMKV storage = storage();
		if (storage != null) {
			try {
				storage.encode(key, now + "\n" + (value == null ? "" : encode(value)));
			} catch (RuntimeException e) {
				Log.w(tag, "could not save", e);
			}
		}
		if (changed && value != null) notifyListeners(key);
	}

	private void notifyListeners(@NonNull String key) {
		main.post(() -> {
			if (listeners.isEmpty()) return;
			for (Listener listener : new ArrayList<>(listeners)) listener.onKnown(key);
		});
	}

	@Nullable
	private Cached<V> cached(@NonNull String key) {
		Cached<V> cached = memory.get(key);
		if (cached != null) return cached == missing ? null : cached;
		Cached<V> stored = readStored(key);
		if (memory.size() >= MAX_IN_MEMORY) {
			memory.clear();
			failed.clear();
		}
		memory.putIfAbsent(key, stored != null ? stored : missing);
		return stored;
	}

	@Nullable
	private Cached<V> readStored(@NonNull String key) {
		MMKV storage = storage();
		if (storage == null) return null;
		try {
			String stored = storage.decodeString(key, null);
			if (stored == null) return null;
			int split = stored.indexOf('\n');
			if (split <= 0) return null;
			long time = Long.parseLong(stored.substring(0, split));
			String payload = stored.substring(split + 1);
			if (payload.isEmpty()) return keepsMissing ? new Cached<>(null, time) : null;
			V value = decode(payload);
			return value != null ? new Cached<>(value, time) : null;
		} catch (RuntimeException e) {
			return null;
		}
	}

	@Nullable
	private synchronized MMKV storage() {
		if (store != null || storeFailed) return store;
		try {
			MMKV opened = MMKV.mmkvWithID(storeId);
			if (opened.count() > maxStored) opened.clearAll();
			store = opened;
		} catch (RuntimeException | UnsatisfiedLinkError e) {
			storeFailed = true;
		}
		return store;
	}
}
