package com.testtube.app.extractor.youtube;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.grack.nanojson.JsonObject;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * Rules for walking browse, search and next responses: what to skip, what a lockup holds and where
 * the next page's token is. The walk itself (FeedWalker) hands videos to NewPipe's item readers.
 */
public final class FeedJson {
	/** Ads, upsells, nudges, banners: anything named like one is skipped, children included. */
	private static final Pattern PROMO_KEY = Pattern.compile(
					"^ad[A-Z]|Ad[A-Z]|(?i:promo|upsell|nudge|masthead|banner|sponsor|searchPyv)");
	/** Parts that never hold feed videos, or only stuff we hide. */
	private static final Set<String> SKIPPED = Set.of(
					"responseContext", "topbar", "header", "frameworkUpdates", "sidebar",
					"adSlotRenderer", "promotedSparklesWebRenderer", "promotedVideoRenderer",
					"backstagePostThreadRenderer", "backstagePostRenderer", "postRenderer",
					"sharedPostRenderer", "chipCloudRenderer", "feedFilterChipBarRenderer",
					"statementBannerRenderer", "brandVideoShelfRenderer", "inlineSurveyRenderer",
					"mastheadRenderer", "bannerPromoRenderer", "primetimePromoRenderer",
					"emergencyOnebox", "clarificationRenderer", "infoPanelContainerRenderer");
	private static final Set<String> SHORTS_KEYS = Set.of(
					"reelShelfRenderer", "reelItemRenderer", "shortsLockupViewModel");

	/** What a lockupViewModel shows. */
	public enum Lockup {
		VIDEO, PLAYLIST, OTHER
	}

	private FeedJson() {
	}

	/** Leave this part out (with everything in it). {@code shorts}: Shorts are wanted. */
	public static boolean skips(@NonNull String key, boolean shorts) {
		return SKIPPED.contains(key) || PROMO_KEY.matcher(key).find() || (!shorts && SHORTS_KEYS.contains(key));
	}

	@NonNull
	public static Lockup lockup(@NonNull JsonObject lockup) {
		return switch (lockup.getString("contentType", "")) {
			case "LOCKUP_CONTENT_TYPE_VIDEO" -> Lockup.VIDEO;
			case "LOCKUP_CONTENT_TYPE_PLAYLIST", "LOCKUP_CONTENT_TYPE_MIX" -> Lockup.PLAYLIST;
			default -> Lockup.OTHER;
		};
	}

	/**
	 * Next page's token from a continuationItemRenderer: straight in its endpoint, or (search, some
	 * feeds) inside a commandExecutorCommand. Null if it has none.
	 */
	@Nullable
	public static String continuation(@NonNull JsonObject renderer) {
		JsonObject endpoint = renderer.getObject("continuationEndpoint");
		String token = endpoint.getObject("continuationCommand").getString("token");
		if (token == null) {
			for (Object command : endpoint.getObject("commandExecutorCommand").getArray("commands")) {
				if (command instanceof JsonObject object) {
					token = object.getObject("continuationCommand").getString("token");
					if (token != null) break;
				}
			}
		}
		return token == null || token.isEmpty() ? null : token;
	}
}
