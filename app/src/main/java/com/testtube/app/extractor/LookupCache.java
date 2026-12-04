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

/**
 * Something per key that rows show once known: looked up in the background a few at a time, newest
 * request first (the rows on screen), kept in memory and on disk, listeners told when it changes.
 * Lookups are capped per run so long scrolls don't flood YouTube.
 */
public abstract class LookupCache<V> {
	private static final long RETRY_MS = TimeUnit.MINUTES.toMillis(10);
	private static final int LOOKUP_THREADS = 2;

	/** Fetches the value for a request. Background thread. */
	public interface Loader<V> {
		@Nullable
		V load(@NonNull String request) throws Exception;
	}

	/** Called on the main thread when a key's value becomes known or changes. */
	public interface Listener {
		@MainThread
		void onKnown(@NonNull String key);
	}

	/** @param value null when the answer was "nothing" (kept only if {@link #keepsMissing}) */
	private record Cached<V>(@Nullable V value, long time) {
	}

	@NonNull
	private final String tag;
	@NonNull
	private final String storeId;
	private final int maxStored;
	private final long staleMs;
	private final int maxLookupsPerRun;
	/** "Nothing" is an answer to keep, not a failure to retry. */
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
	/** Weak, so closed screens aren't kept alive. Main thread only. */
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

	/** Key for a request, null if it can't have one. */
	@Nullable
	abstract String keyOf(@NonNull String request);

	/** What gets kept for a loaded or remembered value, null for "nothing". */
	@Nullable
	abstract V clean(@Nullable V value);

	/** Stored form, no line break before the value's own content starts. */
	@NonNull
	abstract String encode(@NonNull V value);

	/** @return null if unreadable */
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

	/** Value for a request, or null if not known (yet). */
	@Nullable
	final V findFor(@Nullable String request) {
		String key = request != null ? keyOf(request) : null;
		if (key == null) return null;
		Cached<V> cached = cached(key);
		return cached != null ? cached.value() : null;
	}

	/** Keeps a value that came along with something else (a list, the player). */
	final void rememberFor(@Nullable String request, @Nullable V value) {
		String key = request != null ? keyOf(request) : null;
		V kept = clean(value);
		if (key != null && kept != null) save(key, kept);
	}

	/** Looks it up in the background unless known and recent. */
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
			// another list or the player may have brought it meanwhile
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
		// unchanged and saved recently, nothing to write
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
		memory.putIfAbsent(key, stored != null ? stored : missing);
		return stored;
	}

	/** Stored as "time\nvalue", an empty value meaning "nothing". */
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
			// rare, starting over beats tracking ages
			if (opened.count() > maxStored) opened.clearAll();
			store = opened;
		} catch (RuntimeException | UnsatisfiedLinkError e) {
			// no MMKV, memory only
			storeFailed = true;
		}
		return store;
	}
}
