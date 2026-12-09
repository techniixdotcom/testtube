package com.testtube.app.player.sponsor;

import android.util.Log;

import androidx.annotation.NonNull;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.testtube.app.player.common.PlayerPreferences;
import com.testtube.app.util.StringUtils;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class SponsorBlockManager {
	private static final String API_URL = "https://sponsor.ajay.app/api/skipSegments/";
	@NonNull
	private final OkHttpClient client;
	@NonNull
	private final Gson gson;
	@NonNull
	private final PlayerPreferences preferences;
	@NonNull
	private volatile List<long[]> segments = Collections.emptyList();
	private final AtomicInteger loadToken = new AtomicInteger();
	private final AtomicReference<Call> inFlight = new AtomicReference<>();

	public SponsorBlockManager(@NonNull OkHttpClient client, @NonNull Gson gson, @NonNull PlayerPreferences preferences) {
		this.client = client;
		this.gson = gson;
		this.preferences = preferences;
	}

	public void clear() {
		Call call;
		synchronized (inFlight) {
			loadToken.incrementAndGet();
			call = inFlight.getAndSet(null);
		}
		segments = Collections.emptyList();
		if (call != null) call.cancel();
	}

	@NonNull
	public Runnable prepare(@NonNull String videoId) {
		int token = loadToken.incrementAndGet();
		segments = Collections.emptyList();
		return () -> load(videoId, token);
	}

	private void load(@NonNull String videoId, int token) {
		try {
			Set<String> cats = preferences.getSponsorBlockCategories();
			String hash = StringUtils.sha256Hex(videoId).substring(0, 4);
			String categoriesJson = gson.toJson(cats);
			HttpUrl url = HttpUrl.parse(API_URL + hash);
			if (url == null) return;
			url = url.newBuilder().addQueryParameter("service", "YouTube").addQueryParameter("categories", categoriesJson).build();
			Request request = new Request.Builder().url(url).get().build();
			Call call = client.newCall(request);
			synchronized (inFlight) {
				if (token != loadToken.get()) return;
				inFlight.set(call);
			}
			try (Response response = call.execute()) {
				if (!response.isSuccessful()) return;
				try (InputStreamReader reader = new InputStreamReader(response.body().byteStream(), StandardCharsets.UTF_8)) {
					parseSegments(reader, videoId, cats, token);
				}
			} finally {
				inFlight.compareAndSet(call, null);
			}
		} catch (Exception e) {
			if (token == loadToken.get()) {
				Log.e("SponsorBlockManager", "Error loading segments", e);
			}
		}
	}

	private void parseSegments(@NonNull InputStreamReader reader, @NonNull String videoId, @NonNull Set<String> targetCats, int token) {
		JsonElement rootElement = JsonParser.parseReader(reader);
		if (!rootElement.isJsonArray()) return;

		List<long[]> newSegments = new ArrayList<>();
		JsonArray root = rootElement.getAsJsonArray();

		for (JsonElement el : root) {
			JsonObject obj = el.getAsJsonObject();
			if (!obj.has("videoID") || !obj.get("videoID").getAsString().equals(videoId)) continue;
			if (!obj.has("segments")) continue;

			for (JsonElement segEl : obj.getAsJsonArray("segments")) {
				JsonObject seg = segEl.getAsJsonObject();
				if (seg.has("category") && targetCats.contains(seg.get("category").getAsString()) && seg.has("segment")) {
					JsonArray pair = seg.getAsJsonArray("segment");
					if (pair.size() >= 2) {
						newSegments.add(new long[]{(long) (pair.get(0).getAsDouble() * 1000), (long) (pair.get(1).getAsDouble() * 1000)});
					}
				}
			}
		}
		if (token == loadToken.get()) {
			segments = newSegments;
		}
	}

	public List<long[]> getSegments() {
		return segments;
	}
}
