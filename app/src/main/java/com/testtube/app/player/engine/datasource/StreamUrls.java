package com.testtube.app.player.engine.datasource;

import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException;

import com.testtube.app.util.Diagnostics;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

public final class StreamUrls {
	private static final String TAG = "StreamUrls";
	private static final int MAX_STREAMS = 600;
	private static final long RETRY_MS = 30_000L;
	private static final int MAX_REFRESHES = 5;
	private static final long REFRESH_PAUSE_MS = 150L;
	private static final int MAX_BODY_CHARS = 200;

	public interface Source {
		@NonNull
		List<String> freshUrls(@NonNull String videoId) throws Exception;
	}

	private record Attempts(long startedAt, int count) {
	}

	private record Owner(@NonNull String videoId, @NonNull String format, @Nullable String expires) {
	}

	private static final Object LOCK = new Object();
	private static final Object REFRESH_LOCK = new Object();
	private static final Map<String, Owner> OWNERS = new LinkedHashMap<>(64, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Owner> eldest) {
			if (size() <= MAX_STREAMS) return false;
			FRESH.remove(eldest.getKey());
			return true;
		}
	};
	private static final Map<String, String> FRESH = new HashMap<>();
	private static final Map<String, Attempts> ATTEMPTS = new HashMap<>();
	@Nullable
	private static volatile Source source;

	private StreamUrls() {
	}

	public static void setSource(@Nullable Source source) {
		StreamUrls.source = source;
	}

	public static void register(@NonNull String videoId, @NonNull List<String> urls) {
		synchronized (LOCK) {
			for (String url : urls) {
				Uri uri = Uri.parse(url);
				String key = key(uri);
				String format = format(uri);
				if (key == null || format == null) continue;
				Owner owner = new Owner(videoId, format, uri.getQueryParameter("expire"));
				Owner known = OWNERS.put(key, owner);
				if (known != null && !Objects.equals(known.expires(), owner.expires())) FRESH.remove(key);
			}
		}
	}

	@NonNull
	static String current(@NonNull String url) {
		String key = key(Uri.parse(url));
		if (key == null) return url;
		synchronized (LOCK) {
			String fresh = FRESH.get(key);
			return fresh != null ? fresh : url;
		}
	}

	@Nullable
	static String afterRefusal(@NonNull String originalUrl, @NonNull String refusedUrl,
	                           @NonNull InvalidResponseCodeException refused, long position) {
		Log.w(TAG, "HTTP " + refused.responseCode + " " + describe(Uri.parse(refusedUrl)) + " position=" + position
						+ " headers=" + refused.headerFields.keySet() + " body=" + excerpt(refused.responseBody));
		return refused.responseCode == 403 ? refresh(originalUrl, refusedUrl) : null;
	}

	@NonNull
	private static String excerpt(@NonNull byte[] body) {
		String text = new String(body, 0, Math.min(body.length, MAX_BODY_CHARS), StandardCharsets.UTF_8);
		return text.replaceAll("[^\\x20-\\x7E]", " ").trim();
	}

	@Nullable
	private static String refresh(@NonNull String originalUrl, @NonNull String refusedUrl) {
		Source current = source;
		String key = key(Uri.parse(originalUrl));
		if (current == null || key == null) return null;
		synchronized (REFRESH_LOCK) {
			Owner owner;
			int earlier;
			synchronized (LOCK) {
				owner = OWNERS.get(key);
				if (owner == null) return null;
				String fresh = FRESH.get(key);
				if (fresh != null && !fresh.equals(refusedUrl)) return fresh;
				long now = SystemClock.elapsedRealtime();
				Attempts attempts = ATTEMPTS.get(owner.videoId());
				if (attempts == null || now - attempts.startedAt() >= RETRY_MS) attempts = new Attempts(now, 0);
				if (attempts.count() >= MAX_REFRESHES) return null;
				if (ATTEMPTS.size() >= MAX_STREAMS) ATTEMPTS.clear();
				earlier = attempts.count();
				ATTEMPTS.put(owner.videoId(), new Attempts(attempts.startedAt(), earlier + 1));
			}
			List<String> urls;
			try {
				if (earlier > 0) Thread.sleep(earlier * REFRESH_PAUSE_MS);
				urls = current.freshUrls(owner.videoId());
			} catch (InterruptedException cancelled) {
				Thread.currentThread().interrupt();
				giveBack(owner.videoId());
				return null;
			} catch (Exception e) {
				Log.w(TAG, "could not get new stream addresses for " + owner.videoId(), e);
				Diagnostics.notice("YouTube refused the stream address. Getting a new one failed.");
				return null;
			}
			Map<String, String> byFormat = new HashMap<>();
			for (String url : urls) {
				String format = format(Uri.parse(url));
				if (format != null) byFormat.putIfAbsent(format, url);
			}
			synchronized (LOCK) {
				for (Map.Entry<String, Owner> stream : OWNERS.entrySet()) {
					if (!stream.getValue().videoId().equals(owner.videoId())) continue;
					String fresh = byFormat.get(stream.getValue().format());
					if (fresh != null) FRESH.put(stream.getKey(), fresh);
				}
				String fresh = FRESH.get(key);
				boolean swapped = fresh != null && !fresh.equals(refusedUrl);
				Log.w(TAG, "stream refused, " + (swapped ? "continuing with a new address" : "no new address")
								+ " videoId=" + owner.videoId() + " format=" + owner.format()
								+ (swapped ? " " + describe(Uri.parse(fresh)) : ""));
				Diagnostics.notice(swapped ? "YouTube refused the stream address. Swapped it, playback not stopped."
								: "YouTube refused the stream address. No new address found.");
				return swapped ? fresh : null;
			}
		}
	}

	private static void giveBack(@NonNull String videoId) {
		synchronized (LOCK) {
			Attempts attempts = ATTEMPTS.get(videoId);
			if (attempts == null) return;
			ATTEMPTS.put(videoId, new Attempts(attempts.startedAt(), Math.max(0, attempts.count() - 1)));
		}
	}

	@NonNull
	private static String describe(@NonNull Uri uri) {
		long expire = 0L;
		try {
			String value = uri.getQueryParameter("expire");
			if (value != null) expire = Long.parseLong(value) - System.currentTimeMillis() / 1000L;
		} catch (RuntimeException ignored) {
			expire = 0L;
		}
		return "client=" + uri.getQueryParameter("c") + " itag=" + uri.getQueryParameter("itag")
						+ " expiresIn=" + expire + "s pot=" + (uri.getQueryParameter("pot") != null)
						+ " n=" + (uri.getQueryParameter("n") != null) + " range=" + uri.getQueryParameter("range")
						+ " rn=" + uri.getQueryParameter("rn") + " params=" + new TreeSet<>(uri.getQueryParameterNames());
	}

	@Nullable
	private static String key(@NonNull Uri uri) {
		String host = uri.getHost();
		if (host == null || !host.endsWith(".googlevideo.com") || !uri.isHierarchical()) return null;
		String id = uri.getQueryParameter("id");
		String itag = uri.getQueryParameter("itag");
		if (id == null || itag == null) return null;
		String clen = uri.getQueryParameter("clen");
		return id + ':' + itag + ':' + (clen == null ? "" : clen);
	}

	@Nullable
	private static String format(@NonNull Uri uri) {
		if (!uri.isHierarchical()) return null;
		String itag = uri.getQueryParameter("itag");
		if (itag == null) return null;
		String tracks = uri.getQueryParameter("xtags");
		return itag + ':' + (tracks == null ? "" : tracks);
	}
}
