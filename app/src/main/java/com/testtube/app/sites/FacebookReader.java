package com.testtube.app.sites;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;

final class FacebookReader {
	enum Problem {
		LOGIN,
		NO_VIDEO,
		UNREADABLE
	}

	static final class FacebookException extends Exception {
		@NonNull
		final Problem problem;

		FacebookException(@NonNull Problem problem, @NonNull String message) {
			super(message);
			this.problem = problem;
		}
	}

	private static final Pattern HOST = Pattern.compile("(?:[\\w-]+\\.)?facebook\\.com|fb\\.watch|(?:www\\.)?fb\\.com",
					Pattern.CASE_INSENSITIVE);
	private static final Pattern VIDEO_PATH = Pattern.compile(
					"/(?:watch(?:/live)?/?|video\\.php|video/video\\.php|video/embed|reel/\\d+|share/[vr]/[\\w-]+|"
									+ "[^/]+/videos/(?:[^/]+/)?(?:pfbid\\w+|\\d+)|plugins/video\\.php).*",
					Pattern.CASE_INSENSITIVE);
	private static final Pattern VIDEO_ID = Pattern.compile(
					"(?:[?&](?:v|video_id)=|/reel/|/videos/(?:[^/?#]+/)?)(\\d{5,})");
	private static final Pattern STREAM_KEY = Pattern.compile(
					"\"(browser_native_hd_url|playable_url_quality_hd|browser_native_sd_url|playable_url|progressive_url)\""
									+ "\\s*:\\s*\"");
	private static final int MAX_STREAM_LENGTH = 8_000;
	private static final Pattern QUALITY_AFTER = Pattern.compile("\"quality\"\\s*:\\s*\"(HD|SD)\"");
	private static final Pattern OWNER_NAME = Pattern.compile(
					"\"(?:owner|video_owner|owner_as_page)\"\\s*:\\s*\\{[^{}]{0,400}?\"name\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.){1,200})\"");
	private static final Pattern CHALLENGE = Pattern.compile("fetch\\s*\\(\\s*[\"'](/__rd_verify[^\"']+)[\"']");
	private static final Pattern TITLE_TAG = Pattern.compile("<title[^>]*>([^<]{1,500})</title>", Pattern.CASE_INSENSITIVE);
	private static final Pattern DURATION = Pattern.compile("\"playable_duration_in_ms\"\\s*:\\s*(\\d{1,10})");
	private static final Pattern NOT_ID = Pattern.compile("[^A-Za-z0-9._-]+");
	private static final int SAME_VIDEO_WINDOW = 30_000;
	static final String STREAM_USER_AGENT = "facebookexternalhit/1.1";

	private FacebookReader() {
	}

	static boolean isVideoUrl(@Nullable String url) {
		if (url == null) return false;
		HttpUrl parsed = HttpUrl.parse(url);
		if (parsed == null || !HOST.matcher(parsed.host()).matches()) return false;
		if ("fb.watch".equalsIgnoreCase(parsed.host())) return parsed.encodedPath().length() > 1;
		String path = parsed.encodedPath();
		if (!VIDEO_PATH.matcher(path).matches()) return false;
		if ((path.startsWith("/watch") && !path.startsWith("/watch/live")) || path.contains("video.php")) {
			return parsed.queryParameter("v") != null || parsed.queryParameter("video_id") != null
							|| parsed.queryParameter("href") != null;
		}
		return true;
	}

	@WorkerThread
	@NonNull
	static FacebookVideo read(@NonNull OkHttpClient client, @NonNull String url, @NonNull String userAgent)
					throws IOException, FacebookException {
		String pageUrl = www(url);
		WebPage page = WebPage.get(client, pageUrl, userAgent);
		if (page.code == 403) {
			Matcher challenge = CHALLENGE.matcher(page.text);
			if (challenge.find()) {
				HttpUrl verify = page.url.resolve(challenge.group(1));
				if (verify != null) {
					WebPage.postEmpty(client, verify.toString(), userAgent);
					page = WebPage.get(client, pageUrl, userAgent);
				}
			}
		}
		String landed = page.url.encodedPath();
		if (landed.startsWith("/login") || landed.startsWith("/checkpoint")) {
			throw new FacebookException(Problem.LOGIN, "redirected to " + landed);
		}
		if (page.code == 404 || page.code == 410) throw new FacebookException(Problem.NO_VIDEO, "HTTP " + page.code);
		if (page.code < 200 || page.code >= 300) throw new IOException("HTTP " + page.code);

		String videoId = videoId(page.url.toString());
		if (videoId == null) videoId = videoId(url);
		String stream = pickStream(page.text, videoId);
		if (stream == null) {
			if (page.text.contains("id=\"login_form\"") || page.text.contains("id=\"loginbutton\"")
							|| page.text.contains(">You must log in to continue")) {
				throw new FacebookException(Problem.LOGIN, "login form, no video data");
			}
			throw new FacebookException(page.text.contains("og:video") ? Problem.UNREADABLE : Problem.NO_VIDEO,
							"no video file in the page");
		}
		return new FacebookVideo(stream, title(page), author(page.text), page.meta("og:image"),
						page.meta("og:description"), duration(page.text));
	}

	@Nullable
	static String idKey(@Nullable String url) {
		if (!isVideoUrl(url)) return null;
		String number = videoId(url);
		if (number != null) return number;
		HttpUrl parsed = HttpUrl.parse(url);
		if (parsed == null) return null;
		String host = parsed.host().toLowerCase(Locale.ROOT);
		String path = NOT_ID.matcher(parsed.encodedPath()).replaceAll("_");
		path = path.replaceAll("^_+|_+$", "");
		if (path.isEmpty()) return null;
		String key = ("fb.watch".equals(host) ? "w_" : "") + path;
		return key.length() > 120 ? key.substring(0, 120) : key;
	}

	private static long duration(@NonNull String html) {
		Matcher matcher = DURATION.matcher(html);
		if (!matcher.find()) return 0L;
		try {
			return Long.parseLong(matcher.group(1));
		} catch (NumberFormatException e) {
			return 0L;
		}
	}

	@NonNull
	private static String www(@NonNull String url) {
		HttpUrl parsed = HttpUrl.parse(url);
		if (parsed == null) return url;
		String host = parsed.host().toLowerCase(Locale.ROOT);
		if (host.endsWith("facebook.com") && !host.equals("www.facebook.com")) {
			return parsed.newBuilder().host("www.facebook.com").build().toString();
		}
		if (host.equals("fb.com") || host.equals("www.fb.com")) {
			return parsed.newBuilder().host("www.facebook.com").build().toString();
		}
		return url;
	}

	@Nullable
	private static String videoId(@NonNull String url) {
		Matcher matcher = VIDEO_ID.matcher(url);
		return matcher.find() ? matcher.group(1) : null;
	}

	private record Candidate(int position, @NonNull String url, boolean hd) {
	}

	@Nullable
	static String pickStream(@NonNull String html, @Nullable String videoId) {
		List<Candidate> candidates = new ArrayList<>();
		Matcher matcher = STREAM_KEY.matcher(html);
		while (matcher.find()) {
			int end = endOfJsonString(html, matcher.end());
			if (end < 0) continue;
			String decoded = WebPage.unescapeJson(html.substring(matcher.end(), end));
			if (decoded == null || !decoded.startsWith("https://") || decoded.contains(".mpd")) continue;
			String key = matcher.group(1);
			boolean hd = key.contains("hd");
			if (key.equals("progressive_url")) {
				Matcher quality = QUALITY_AFTER.matcher(html);
				quality.region(end, Math.min(html.length(), end + 300));
				hd = quality.find() && "HD".equals(quality.group(1));
			}
			candidates.add(new Candidate(matcher.start(), decoded, hd));
		}
		if (candidates.isEmpty()) return null;

		List<Integer> idPositions = new ArrayList<>();
		if (videoId != null) {
			for (String form : new String[]{"\"id\":\"" + videoId + "\"", "\"videoId\":\"" + videoId + "\"",
							"\"video_id\":\"" + videoId + "\""}) {
				int at = html.indexOf(form);
				while (at >= 0) {
					idPositions.add(at);
					at = html.indexOf(form, at + form.length());
				}
			}
		}
		int anchor = candidates.get(0).position();
		int bestDistance = Integer.MAX_VALUE;
		if (!idPositions.isEmpty()) {
			for (Candidate candidate : candidates) {
				for (int at : idPositions) {
					int distance = Math.abs(candidate.position() - at);
					if (distance < bestDistance) {
						bestDistance = distance;
						anchor = candidate.position();
					}
				}
			}
			if (bestDistance > SAME_VIDEO_WINDOW) anchor = candidates.get(0).position();
		}
		Candidate best = null;
		for (Candidate candidate : candidates) {
			if (Math.abs(candidate.position() - anchor) > SAME_VIDEO_WINDOW / 2) continue;
			if (best == null || candidate.hd() && !best.hd()) best = candidate;
		}
		return best != null ? best.url() : candidates.get(0).url();
	}

	private static int endOfJsonString(@NonNull String text, int start) {
		int limit = Math.min(text.length(), start + MAX_STREAM_LENGTH);
		for (int i = start; i < limit; i++) {
			char c = text.charAt(i);
			if (c == '\\') {
				i++;
			} else if (c == '"') {
				return i;
			} else if (c == '\n' || c == '\r') {
				return -1;
			}
		}
		return -1;
	}

	@Nullable
	private static String title(@NonNull WebPage page) {
		String title = page.meta("og:title");
		if (title == null) {
			Matcher matcher = TITLE_TAG.matcher(page.text);
			if (matcher.find()) title = WebPage.unescapeHtml(matcher.group(1)).trim();
		}
		if (title == null) return null;
		if (title.endsWith(" | Facebook")) title = title.substring(0, title.length() - " | Facebook".length()).trim();
		if (title.equalsIgnoreCase("Facebook") || title.isEmpty()) return null;
		return title;
	}

	@Nullable
	private static String author(@NonNull String html) {
		Matcher matcher = OWNER_NAME.matcher(html);
		if (!matcher.find()) return null;
		String name = WebPage.unescapeJson(matcher.group(1));
		return name == null || name.isBlank() ? null : name.trim();
	}
}
