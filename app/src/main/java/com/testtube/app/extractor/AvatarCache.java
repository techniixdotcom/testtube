package com.testtube.app.extractor;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Channel avatars for list rows. Anything seen in a list is remembered; channels never seen
 * (followed without an account, playlist entries) get looked up once. Requests are channel links.
 */
public final class AvatarCache extends LookupCache<String> {
	/** 36dp at xxhdpi. */
	private static final String ROW_SIZE = "=s108";
	private static final Pattern IMAGE_SIZE = Pattern.compile("=s\\d{2,4}(?=-|$)");
	private static final Pattern CHANNEL_PATH = Pattern.compile(
					"^https?://(?:[a-z0-9-]+\\.)?youtube\\.com/((?:@|c/|user/)[^/?#]+)", Pattern.CASE_INSENSITIVE);

	private static final class Holder {
		static final AvatarCache INSTANCE = new AvatarCache();
	}

	private AvatarCache() {
		// no avatar found is a failure to retry later, not an answer
		super("AvatarCache", "channel_avatars", 4000, TimeUnit.DAYS.toMillis(30), 80, false);
	}

	@NonNull
	public static AvatarCache get() {
		return Holder.INSTANCE;
	}

	/** Same key for every link to a channel: id if present, else handle or custom path. */
	@Nullable
	public static String key(@Nullable String channelUrl) {
		if (channelUrl == null || channelUrl.isBlank()) return null;
		String id = LocalSubscriptions.channelIdOf(channelUrl);
		if (id != null) return id;
		Matcher matcher = CHANNEL_PATH.matcher(channelUrl.trim());
		return matcher.find() ? matcher.group(1).toLowerCase(Locale.ROOT) : null;
	}

	/** Asks YouTube's image server for row size. Other link formats stay as they are. */
	@Nullable
	public static String rowSize(@Nullable String imageUrl) {
		if (imageUrl == null || imageUrl.isBlank()) return null;
		String url = imageUrl.startsWith("//") ? "https:" + imageUrl : imageUrl;
		if (!url.startsWith("https://")) return null;
		boolean youtubeImage = url.startsWith("https://yt3.ggpht.com/") || url.startsWith("https://yt3.googleusercontent.com/")
						|| url.startsWith("https://lh3.googleusercontent.com/");
		if (!youtubeImage) return url;
		Matcher matcher = IMAGE_SIZE.matcher(url);
		return matcher.find() ? matcher.replaceFirst(ROW_SIZE) : url;
	}

	/** Avatar for a channel link, or null if not known yet. */
	@Nullable
	public String find(@Nullable String channelUrl) {
		return findFor(channelUrl);
	}

	public void remember(@Nullable String channelUrl, @Nullable String avatarUrl) {
		rememberFor(channelUrl, avatarUrl);
	}

	/** Stores the avatars that came with a list. */
	public void rememberAll(@NonNull List<FeedItem> items) {
		for (FeedItem item : items) {
			if (item.authorAvatarUrl() != null) remember(item.authorUrl(), item.authorAvatarUrl());
		}
	}

	@Nullable
	@Override
	String keyOf(@NonNull String channelUrl) {
		return key(channelUrl);
	}

	@Nullable
	@Override
	String clean(@Nullable String avatarUrl) {
		return rowSize(avatarUrl);
	}

	@NonNull
	@Override
	String encode(@NonNull String avatarUrl) {
		return avatarUrl;
	}

	@NonNull
	@Override
	String decode(@NonNull String stored) {
		return stored;
	}
}
