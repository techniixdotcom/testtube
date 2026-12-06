package com.testtube.app.extractor;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonWriter;
import com.testtube.app.Constant;
import com.testtube.app.extractor.youtube.TvNext;

import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;
import org.schabi.newpipe.extractor.utils.JsonUtils;
import org.schabi.newpipe.extractor.utils.Utils;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A video's suggestions as YouTube's TV app gets them: one shelf about the video itself, asked
 * for signed out so the account's history doesn't steer it. Null whenever YouTube gives nothing,
 * so callers fall back to the web suggestions.
 */
final class TvSuggestions {
	/** InnerTube's id for TVHTML5; requests with it get no browser cookies (DownloaderImpl). */
	static final String CLIENT_ID = "7";
	private static final String CLIENT_NAME = "TVHTML5";
	private static final String CLIENT_VERSION = "7.20260901.15.00";
	private static final String USER_AGENT = "Mozilla/5.0 (Linux armeabi-v7a; Android 7.1.2; Fire OS 6.0) "
					+ "Cobalt/22.lts.3.306369-gold (unlike Gecko) v8/8.8.278.8-jit gles Starboard/13, "
					+ "Amazon_ATV_mediatek8695_2019/NS6294 (Amazon, AFTMM, Wireless) "
					+ "com.amazon.firetv.youtube/22.3.r2.v66.0";
	private static final String ORIGIN = "https://www.youtube.com";
	private static final String REFERER = ORIGIN + "/tv";
	private static final String URL = YoutubeParsingHelper.YOUTUBEI_V1_URL + "next?prettyPrint=false";
	/** Marks our continuation tokens apart from the web ones. */
	private static final String TOKEN_PREFIX = "tv:";
	/** After this many misses in a row, the TV client rests (YouTube may have retired its version). */
	private static final int MISSES_BEFORE_REST = 3;
	private static final long REST_MS = 60L * 60L * 1000L;
	private static final String TAG = "TvSuggestions";

	private static final AtomicInteger misses = new AtomicInteger();
	private static volatile long restUntil;

	private TvSuggestions() {
	}

	static boolean isToken(@Nullable String continuation) {
		return continuation != null && continuation.startsWith(TOKEN_PREFIX);
	}

	/** The video's suggestion shelf with its autoplay pick first; null if there's none to show. */
	@Nullable
	static FeedClient.FeedPage first(@NonNull String videoId, boolean signedIn)
					throws InterruptedIOException, ReCaptchaException {
		if (System.currentTimeMillis() < restUntil) return null;
		JsonObject response = post("videoId", videoId);
		if (response == null) return null;
		TvNext.Page page = TvNext.suggestions(response, videoId);
		List<FeedItem> items = items(page.tiles());
		if (items.isEmpty()) {
			missed();
			return null;
		}
		misses.set(0);
		String autoplay = TvNext.autoplayId(response);
		if (autoplay != null) {
			for (int i = 1; i < items.size(); i++) {
				if (autoplay.equals(items.get(i).videoId())) {
					items.add(0, items.remove(i));
					break;
				}
			}
		}
		return new FeedClient.FeedPage(items, token(page.continuation()), signedIn);
	}

	/**
	 * More of the shelf.
	 * @param continuation a token from {@link #first} or an earlier page ({@link #isToken})
	 */
	@NonNull
	static FeedClient.FeedPage more(@NonNull String videoId, @NonNull String continuation, boolean signedIn)
					throws IOException, ExtractionException {
		JsonObject response = post("continuation", continuation.substring(TOKEN_PREFIX.length()));
		if (response == null) throw new IOException("TV suggestions failed");
		TvNext.Page page = TvNext.more(response, videoId);
		return new FeedClient.FeedPage(items(page.tiles()), token(page.continuation()), signedIn);
	}

	@Nullable
	private static String token(@Nullable String continuation) {
		return continuation == null ? null : TOKEN_PREFIX + continuation;
	}

	private static void missed() {
		if (misses.incrementAndGet() >= MISSES_BEFORE_REST) {
			misses.set(0);
			restUntil = System.currentTimeMillis() + REST_MS;
			Log.w(TAG, "no TV suggestions lately, using the web ones for a while");
		}
	}

	/** The response, or null if YouTube refused or answered something unreadable. */
	@Nullable
	private static JsonObject post(@NonNull String key, @NonNull String value)
					throws InterruptedIOException, ReCaptchaException {
		Localization localization = NewPipe.getPreferredLocalization();
		ContentCountry country = NewPipe.getPreferredContentCountry();
		JsonObject body = JsonObject.builder()
						.object("context")
							.object("client")
								.value("clientName", CLIENT_NAME)
								.value("clientVersion", CLIENT_VERSION)
								.value("clientScreen", "WATCH")
								.value("userAgent", USER_AGENT)
								.value("hl", localization.getLocalizationCode())
								.value("gl", country.getCountryCode())
								.value("utcOffsetMinutes", 0)
								.object("tvAppInfo")
									.value("appQuality", "TV_APP_QUALITY_FULL_ANIMATION")
									.value("zylonLeftNav", true)
								.end()
								.value("webpSupport", false)
								.value("animatedWebpSupport", true)
							.end()
							.object("request")
								.value("useSsl", true)
								.array("internalExperimentFlags")
								.end()
							.end()
							.object("user")
								.value("lockedSafetyMode", false)
							.end()
						.end()
						.value(key, value)
						.value("racyCheckOk", true)
						.value("contentCheckOk", true)
						.done();
		Map<String, List<String>> headers = new HashMap<>();
		headers.put("User-Agent", List.of(USER_AGENT));
		headers.put("X-YouTube-Client-Name", List.of(CLIENT_ID));
		headers.put("X-YouTube-Client-Version", List.of(CLIENT_VERSION));
		headers.put("Origin", List.of(ORIGIN));
		headers.put("Referer", List.of(REFERER));
		try {
			Response response = NewPipe.getDownloader().postWithContentTypeJson(URL, headers,
							JsonWriter.string(body).getBytes(StandardCharsets.UTF_8), localization);
			return JsonUtils.toJsonObject(YoutubeParsingHelper.getValidJsonResponseBody(response));
		} catch (InterruptedIOException | ReCaptchaException e) {
			// cancelled, or YouTube wants us slower: the web request wouldn't fare better
			throw e;
		} catch (IOException | ExtractionException | RuntimeException e) {
			Log.w(TAG, "TV suggestions failed", e);
			missed();
			return null;
		}
	}

	@NonNull
	private static List<FeedItem> items(@NonNull List<TvNext.Tile> tiles) {
		List<FeedItem> out = new ArrayList<>();
		for (TvNext.Tile tile : tiles) {
			long views = views(tile.viewsText());
			// no duration, not live, no views, no date: promo, not a video (as FeedWalker)
			if (tile.durationSeconds() <= 0 && !tile.live() && views < 0 && tile.published() == null) continue;
			String channelUrl = tile.channelId() == null ? null : Constant.HOME_URL + "/channel/" + tile.channelId();
			out.add(new FeedItem(FeedItem.Kind.VIDEO, FeedClient.watchUrl(tile.videoId()), tile.videoId(),
							tile.title(), tile.author(), channelUrl, FeedItem.thumbnailFor(tile.videoId()),
							tile.durationSeconds(), views, tile.published(), tile.live()));
		}
		return out;
	}

	private static long views(@Nullable String text) {
		if (text == null) return -1L;
		try {
			return Utils.mixedNumberWordToLong(text);
		} catch (NumberFormatException | ExtractionException e) {
			return -1L;
		}
	}
}
