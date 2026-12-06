package com.testtube.app.filter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.tencent.mmkv.MMKV;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Channels saved under one key, matched by URL path or, as links don't always agree, by name. Every
 * list row asks, so lookups use an index rebuilt only on change.
 */
final class ChannelList {
	@NonNull
	private final MMKV mmkv;
	@NonNull
	private final Gson gson;
	@NonNull
	private final String key;
	@Nullable
	private volatile Index index;

	ChannelList(@NonNull MMKV mmkv, @NonNull Gson gson, @NonNull String key) {
		this.mmkv = mmkv;
		this.gson = gson;
		this.key = key;
	}

	@NonNull
	synchronized List<ListedChannel> all() {
		String json = mmkv.decodeString(key, null);
		List<ListedChannel> out = new ArrayList<>();
		if (json == null || json.isBlank()) return out;
		try {
			ListedChannel[] items = gson.fromJson(json, ListedChannel[].class);
			if (items == null) return out;
			for (ListedChannel item : items) {
				if (item != null && item.name() != null && !item.name().isBlank()) out.add(item);
			}
		} catch (RuntimeException e) {
			mmkv.removeValueForKey(key);
		}
		return out;
	}

	/**
	 * Adds a channel, replacing an entry for the same one.
	 * @return false if there's neither a usable name nor a link
	 */
	synchronized boolean add(@Nullable String name, @Nullable String url, @Nullable String altUrl) {
		String path = ContentFilters.channelPath(url);
		String altPath = ContentFilters.channelPath(altUrl);
		if (path == null) {
			path = altPath;
			altPath = null;
		} else if (path.equals(altPath)) {
			altPath = null;
		}
		String display = name == null ? "" : ContentFilters.NAME_SEPARATOR.split(name, 2)[0].trim();
		if (display.isEmpty()) display = path != null ? path : "";
		if (display.isEmpty()) return false;
		String finalDisplay = display;
		String finalPath = path;
		String finalAltPath = altPath;
		List<ListedChannel> items = all();
		items.removeIf(item -> matches(item, finalDisplay, finalPath) || matches(item, finalDisplay, finalAltPath));
		items.add(new ListedChannel(display, path, altPath));
		write(items);
		return true;
	}

	/** Removes every entry for the channel with this name or link. */
	synchronized void remove(@Nullable String name, @Nullable String url) {
		String path = ContentFilters.channelPath(url);
		List<ListedChannel> items = all();
		if (items.removeIf(item -> matches(item, name, path))) write(items);
	}

	/** Removes exactly these entries. */
	synchronized void removeAll(@NonNull List<ListedChannel> channels) {
		List<ListedChannel> items = all();
		if (items.removeAll(channels)) write(items);
	}

	boolean contains(@Nullable String name, @Nullable String url) {
		Index current = index();
		String path = ContentFilters.channelPath(url);
		if (path != null && current.paths().contains(path)) return true;
		String normalized = ContentFilters.normalizeName(name);
		return !normalized.isEmpty() && current.names().contains(normalized);
	}

	private void write(@NonNull List<ListedChannel> items) {
		if (items.isEmpty()) mmkv.removeValueForKey(key);
		else mmkv.encode(key, gson.toJson(items.toArray(new ListedChannel[0])));
		index = null;
	}

	private static boolean matches(@NonNull ListedChannel item, @Nullable String name, @Nullable String path) {
		if (path != null && (path.equals(item.path()) || path.equals(item.altPath()))) return true;
		String normalized = ContentFilters.normalizeName(name);
		return !normalized.isEmpty() && normalized.equals(ContentFilters.normalizeName(item.name()));
	}

	@NonNull
	private Index index() {
		Index current = index;
		if (current != null) return current;
		synchronized (this) {
			if (index != null) return index;
			Set<String> paths = new HashSet<>();
			Set<String> names = new HashSet<>();
			for (ListedChannel item : all()) {
				if (item.path() != null) paths.add(item.path());
				if (item.altPath() != null) paths.add(item.altPath());
				String normalized = ContentFilters.normalizeName(item.name());
				if (!normalized.isEmpty()) names.add(normalized);
			}
			current = new Index(Set.copyOf(paths), Set.copyOf(names));
			index = current;
			return current;
		}
	}

	private record Index(@NonNull Set<String> paths, @NonNull Set<String> names) {
	}
}
