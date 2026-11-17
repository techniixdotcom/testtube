package com.testtube.app.extractor;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeStreamLinkHandlerFactory;

import java.util.Locale;
import java.util.regex.Pattern;

/** Links pasted into the search box, so they open or show up instead of being searched as text. */
public final class SearchLinks {
	/** host.tld/path without a scheme, the way people often copy them. */
	private static final Pattern BARE_LINK = Pattern.compile("(?i)(?:[a-z0-9-]+\\.)+[a-z]{2,}/\\S*");
	/** Bare hosts that count even without a path. */
	private static final Pattern BARE_YOUTUBE = Pattern.compile("(?i)(?:[a-z0-9-]+\\.)*(?:youtube\\.com|youtu\\.be)");
	private static final String TRAILING_PUNCTUATION = ".,;:!?)]}>\"'»”’";

	private SearchLinks() {
	}

	/** First link in the text as an https URL, or null if it's just words. */
	@Nullable
	public static String find(@NonNull String text) {
		for (String token : text.trim().split("\\s+")) {
			String link = trim(token);
			if (link.isEmpty()) continue;
			String lower = link.toLowerCase(Locale.ROOT);
			if (lower.startsWith("https://")) return link;
			if (lower.startsWith("http://")) return "https://" + link.substring(7);
			if (BARE_LINK.matcher(link).matches() || BARE_YOUTUBE.matcher(link).matches()) return "https://" + link;
		}
		return null;
	}

	/** YouTube video id of a link (watch, youtu.be, Shorts, live, embed, music), or null. */
	@Nullable
	public static String videoId(@NonNull String url) {
		try {
			return YoutubeStreamLinkHandlerFactory.getInstance().getId(url);
		} catch (Exception e) {
			return null;
		}
	}

	@NonNull
	private static String trim(@NonNull String token) {
		int start = 0;
		int end = token.length();
		while (start < end && "([{<\"'«“‘".indexOf(token.charAt(start)) >= 0) start++;
		while (end > start && TRAILING_PUNCTUATION.indexOf(token.charAt(end - 1)) >= 0) end--;
		return token.substring(start, end);
	}
}
