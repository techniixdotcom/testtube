package com.testtube.app.player.queue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.tencent.mmkv.MMKV;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

public final class QueueRepository {
	static final String KEY_QUEUE_ITEMS = "local_queue_items";
	static final String KEY_QUEUE_ENABLED = "local_queue_enabled";
	static final String KEY_PLAY_NEXT = "local_queue_play_next";
	private static final Type LIST_TYPE = new TypeToken<List<QueueItem>>() {
	}.getType();

	@NonNull
	private final MMKV mmkv;
	@NonNull
	private final Gson gson;
	@NonNull
	private final List<QueueInvalidationListener> listeners = new ArrayList<>();
	@NonNull
	private final MutableLiveData<QueueState> state;
	@Nullable
	private List<QueueItem> cache;

	public QueueRepository(@NonNull MMKV mmkv, @NonNull Gson gson) {
		this.mmkv = mmkv;
		this.gson = gson;
		mmkv.removeValueForKey(KEY_PLAY_NEXT);
		mmkv.removeValueForKey(KEY_QUEUE_ENABLED);
		this.state = new MutableLiveData<>(snapshotState());
	}

	public synchronized void addListener(@NonNull QueueInvalidationListener listener) {
		if (!listeners.contains(listener)) {
			listeners.add(listener);
		}
	}

	public synchronized void removeListener(@NonNull QueueInvalidationListener listener) {
		listeners.remove(listener);
	}

	@NonNull
	public LiveData<QueueState> getState() {
		return state;
	}

	@NonNull
	public synchronized List<QueueItem> getItems() {
		return readItems();
	}

	public void add(@NonNull QueueItem item) {
		synchronized (this) {
			List<QueueItem> items = readItems();
			items.removeIf(it -> sameVideo(it, item));
			items.add(item);
			writeItems(items);
		}
		notifyListeners();
	}

	public void addAll(@NonNull List<QueueItem> added) {
		if (added.isEmpty()) return;
		synchronized (this) {
			List<QueueItem> items = readItems();
			for (QueueItem item : added) {
				items.removeIf(it -> sameVideo(it, item));
				items.add(item);
			}
			writeItems(items);
		}
		notifyListeners();
	}

	public boolean addNext(@NonNull QueueItem item, @Nullable String playingVideoId) {
		String videoId = item.getVideoId();
		if (videoId == null || videoId.equals(playingVideoId)) return false;
		synchronized (this) {
			List<QueueItem> items = readItems();
			items.removeIf(it -> sameVideo(it, item));
			int playing = -1;
			for (int i = 0; i < items.size(); i++) {
				if (Objects.equals(items.get(i).getVideoId(), playingVideoId)) {
					playing = i;
					break;
				}
			}
			items.add(playing >= 0 ? playing + 1 : 0, item);
			writeItems(items);
		}
		notifyListeners();
		return true;
	}

	public boolean remove(@NonNull String videoId) {
		boolean removed = false;
		synchronized (this) {
			List<QueueItem> items = readItems();
			Iterator<QueueItem> iterator = items.iterator();
			while (iterator.hasNext()) {
				if (Objects.equals(iterator.next().getVideoId(), videoId)) {
					iterator.remove();
					removed = true;
					break;
				}
			}
			if (removed) {
				writeItems(items);
			}
		}
		if (removed) {
			notifyListeners();
		}
		return removed;
	}

	public void reorder(@NonNull List<QueueItem> order) {
		synchronized (this) {
			List<QueueItem> rest = readItems();
			List<QueueItem> next = new ArrayList<>(rest.size());
			for (QueueItem wanted : order) {
				Iterator<QueueItem> stored = rest.iterator();
				while (stored.hasNext()) {
					QueueItem item = stored.next();
					if (sameVideo(item, wanted)) {
						next.add(item);
						stored.remove();
						break;
					}
				}
			}
			next.addAll(rest);
			if (next.equals(readItems())) return;
			writeItems(next);
		}
		notifyListeners();
	}

	public synchronized boolean containsVideo(@Nullable String videoId) {
		if (videoId == null) return false;
		for (QueueItem item : readItems()) {
			if (Objects.equals(item.getVideoId(), videoId)) return true;
		}
		return false;
	}

	public synchronized boolean hasItems() {
		return !readItems().isEmpty();
	}

	public void clear() {
		synchronized (this) {
			cache = new ArrayList<>();
			mmkv.removeValueForKey(KEY_QUEUE_ITEMS);
		}
		notifyListeners();
	}

	@Nullable
	public synchronized QueueItem findRelative(@Nullable String videoId, int offset) {
		List<QueueItem> items = readItems();
		if (items.isEmpty() || offset == 0) return null;
		int index = indexOf(items, videoId);
		if (index < 0) {
			return offset > 0 ? items.get(0) : items.get(items.size() - 1);
		}
		int target = index + offset;
		if (target < 0 || target >= items.size()) return null;
		return items.get(target);
	}

	@Nullable
	public synchronized QueueItem findRandom(@Nullable String videoId) {
		List<QueueItem> items = readItems();
		if (items.isEmpty()) return null;
		if (items.size() == 1) return items.get(0);
		int index = indexOf(items, videoId);
		List<QueueItem> candidates = new ArrayList<>(items);
		if (index >= 0) candidates.remove(index);
		if (candidates.isEmpty()) return items.get(0);
		return candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
	}

	private int indexOf(@NonNull List<QueueItem> items, @Nullable String videoId) {
		if (videoId == null) return -1;
		for (int i = 0; i < items.size(); i++) {
			if (Objects.equals(items.get(i).getVideoId(), videoId)) return i;
		}
		return -1;
	}

	private boolean sameVideo(@NonNull QueueItem first, @NonNull QueueItem second) {
		if (first.getVideoId() == null || second.getVideoId() == null) return false;
		return Objects.equals(first.getVideoId(), second.getVideoId());
	}

	@NonNull
	private List<QueueItem> readItems() {
		if (cache == null) cache = loadItems();
		return new ArrayList<>(cache);
	}

	@NonNull
	private List<QueueItem> loadItems() {
		String json = mmkv.decodeString(KEY_QUEUE_ITEMS, null);
		if (json == null || json.isBlank()) return new ArrayList<>();
		try {
			List<QueueItem> stored = gson.fromJson(json, LIST_TYPE);
			return stored != null ? stored : new ArrayList<>();
		} catch (RuntimeException ignored) {
			return new ArrayList<>();
		}
	}

	private void notifyListeners() {
		QueueState queueState = snapshotState();
		state.postValue(queueState);
		final List<QueueInvalidationListener> out;
		synchronized (this) {
			if (listeners.isEmpty()) return;
			out = new ArrayList<>(listeners);
		}
		for (QueueInvalidationListener listener : out) {
			listener.onQueueInvalidated();
		}
	}

	private void writeItems(@NonNull List<QueueItem> items) {
		cache = new ArrayList<>(items);
		mmkv.encode(KEY_QUEUE_ITEMS, gson.toJson(items, LIST_TYPE));
	}

	@NonNull
	private synchronized QueueState snapshotState() {
		return new QueueState(readItems());
	}
}
