package com.testtube.app.alerts;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.tencent.mmkv.MMKV;
import com.testtube.app.AppSettings;
import com.testtube.app.extractor.NotificationClient;
import com.testtube.app.extractor.youtube.NotificationResponses.Item;
import com.testtube.app.util.NetworkWatcher;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

public final class CommentAlerts {
	public interface Listener {
		@MainThread
		void onStateChanged();

		@MainThread
		void onArrived(@NonNull Item newest, int count);
	}

	private static final String TAG = "CommentAlerts";
	private static final long CHECK_MS = 15L * 60_000L;
	private static final long MIN_GAP_MS = 5L * 60_000L;
	private static final long MAX_WAIT_MS = 60L * 60_000L;
	private static final long LIST_REFRESH_MS = 60L * 60_000L;
	private static final int MAX_KNOWN = 300;

	private static final String STORE_ID = "testtube_comment_alerts";
	private static final String KEY_CHECKED_AT = "checked_at";
	private static final String KEY_LISTED_AT = "listed_at";
	private static final String KEY_COUNT = "count";
	private static final String KEY_FAILURES = "failures";
	private static final String KEY_KNOWN = "known";
	private static final String KEY_PRIMED = "primed";
	private static final String KEY_HAS_NEW = "has_new";

	@NonNull
	private final NotificationClient client;
	@NonNull
	private final NetworkWatcher network;
	@NonNull
	private final Handler main = new Handler(Looper.getMainLooper());
	@NonNull
	private final Runnable check = this::check;
	@NonNull
	private final MMKV store = MMKV.mmkvWithID(STORE_ID);
	@Nullable
	private Listener listener;
	private boolean started;
	private boolean busy;

	public CommentAlerts(@NonNull NotificationClient client, @NonNull NetworkWatcher network) {
		this.client = client;
		this.network = network;
	}

	@MainThread
	public void setListener(@Nullable Listener listener) {
		this.listener = listener;
	}

	public boolean available() {
		return AppSettings.commentAlertsEnabled() && client.isSignedIn();
	}

	public boolean hasNew() {
		return available() && store.decodeBool(KEY_HAS_NEW, false);
	}

	@MainThread
	public void start() {
		started = true;
		schedule(true);
	}

	@MainThread
	public void stop() {
		started = false;
		main.removeCallbacks(check);
	}

	@MainThread
	public void refresh() {
		if (listener != null) listener.onStateChanged();
		if (started) schedule(true);
	}

	@MainThread
	public void forget() {
		main.removeCallbacks(check);
		store.clearAll();
		if (listener != null) listener.onStateChanged();
		if (started) schedule(true);
	}

	@MainThread
	public void open(@NonNull BiConsumer<List<Item>, Throwable> result) {
		list(true, result);
	}

	private void schedule(boolean resumed) {
		main.removeCallbacks(check);
		if (!started) return;
		long now = System.currentTimeMillis();
		long checkedAt = Math.min(store.decodeLong(KEY_CHECKED_AT, 0L), now);
		int failures = store.decodeInt(KEY_FAILURES, 0);
		long gap = failures > 0 ? Math.min(CHECK_MS << Math.min(failures, 4), MAX_WAIT_MS)
						: resumed ? MIN_GAP_MS : CHECK_MS;
		main.postDelayed(check, Math.max(0L, checkedAt + gap - now));
	}

	private void check() {
		if (!started) return;
		if (busy || !available() || !network.isOnline()) {
			main.postDelayed(check, CHECK_MS);
			return;
		}
		busy = true;
		long now = System.currentTimeMillis();
		store.encode(KEY_CHECKED_AT, now);
		client.unseenCount().whenComplete((count, error) -> main.post(() -> {
			busy = false;
			if (error != null || count == null) {
				failed(error);
				return;
			}
			int before = store.decodeInt(KEY_COUNT, 0);
			store.encode(KEY_COUNT, count);
			store.encode(KEY_FAILURES, 0);
			boolean changed = count > 0 && count != before;
			boolean stale = count < 0 && now - store.decodeLong(KEY_LISTED_AT, 0L) >= LIST_REFRESH_MS;
			if (changed || stale) list(false, null);
			else schedule(false);
		}));
	}

	private void failed(@Nullable Throwable error) {
		Log.w(TAG, "notification check failed", error);
		store.encode(KEY_FAILURES, Math.min(store.decodeInt(KEY_FAILURES, 0) + 1, 8));
		schedule(false);
	}

	private void list(boolean opened, @Nullable BiConsumer<List<Item>, Throwable> result) {
		if (!available()) {
			if (result != null) result.accept(null, new IllegalStateException("Not signed in"));
			return;
		}
		store.encode(KEY_LISTED_AT, System.currentTimeMillis());
		client.inbox().whenComplete((items, error) -> main.post(() -> {
			if (error != null || items == null) {
				if (result != null) result.accept(null, error);
				else failed(error);
				return;
			}
			remember(items, opened);
			if (result != null) result.accept(items, null);
			else schedule(false);
		}));
	}

	private void remember(@NonNull List<Item> items, boolean opened) {
		Set<String> known = new LinkedHashSet<>();
		Set<String> stored = store.decodeStringSet(KEY_KNOWN, null);
		if (stored != null) known.addAll(stored);
		boolean primed = store.decodeBool(KEY_PRIMED, false);
		List<Item> fresh = new ArrayList<>();
		Set<String> current = new LinkedHashSet<>();
		for (Item item : items) {
			current.add(item.id());
			if (!item.read() && !known.contains(item.id())) fresh.add(item);
		}
		if (current.size() < MAX_KNOWN) {
			for (String id : known) {
				if (current.size() >= MAX_KNOWN) break;
				current.add(id);
			}
		}
		store.encode(KEY_KNOWN, current);
		store.encode(KEY_PRIMED, true);
		boolean announce = !opened && primed && !fresh.isEmpty();
		if (opened) store.encode(KEY_HAS_NEW, false);
		else if (announce) store.encode(KEY_HAS_NEW, true);
		if (listener == null) return;
		listener.onStateChanged();
		if (announce) listener.onArrived(fresh.get(0), fresh.size());
	}
}
