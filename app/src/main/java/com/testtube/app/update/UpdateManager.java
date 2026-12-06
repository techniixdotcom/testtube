package com.testtube.app.update;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tencent.mmkv.MMKV;
import com.testtube.app.BuildConfig;
import com.testtube.app.R;
import com.testtube.app.ui.Dialogs;
import com.testtube.app.util.Threads;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Says when GitHub has a newer release and opens its page; the APK is downloaded and installed
 * there, by the browser and Android's installer. The app never installs anything itself. Off in
 * F-Droid's builds ({@link #available}).
 */
public final class UpdateManager {
	private static final String LATEST_URL =
					"https://api.github.com/repos/techniixdotcom/testtube/releases/latest";
	/** Newest first, pre-releases included ("latest" skips them). */
	private static final String RELEASES_URL =
					"https://api.github.com/repos/techniixdotcom/testtube/releases?per_page=20";
	/** Letter prefix allowed, with or without a separator: "2.1.1", "v2.1.1", "v.2.1.1", "V 2.1.1". */
	private static final Pattern VERSION = Pattern.compile("(?i)[a-z]*[ ._-]?(\\d+(?:\\.\\d+)*)(.*)");
	private static final Pattern TRAILING_NUMBER = Pattern.compile("(\\d+)\\D*$");
	private static final String DOWNLOAD_PREFIX =
					"https://github.com/techniixdotcom/testtube/releases/download/";
	/** Built from the tag, not taken from the response. */
	private static final String RELEASE_PAGE_PREFIX =
					"https://github.com/techniixdotcom/testtube/releases/tag/";
	/** APK name before the version in a release: testtube3.0.4.apk (BUILD.sh names it the same). */
	static final String APK_PREFIX = "testtube";
	private static final String KEY_AUTO = "update_auto_check";
	private static final String KEY_PRERELEASES = "update_prereleases";
	private static final String KEY_SNOOZED_TAG = "update_snoozed_tag";
	private static final String KEY_SNOOZED_UNTIL = "update_snoozed_until";
	private static final long START_DELAY_MS = 5_000L;
	private static final long SNOOZE_MS = 24L * 60 * 60 * 1000;
	private static final int NOTES_LIMIT = 600;
	/** Where versions before 3.0.8 downloaded updates; emptied once, then gone. */
	private static final String OLD_UPDATE_DIR = "updates";

	private record Release(String tag, String notes, boolean prerelease) {
	}

	private final OkHttpClient client;
	private final MMKV store = MMKV.defaultMMKV();
	private final ExecutorService executor = Threads.serial("testtube-update");

	public UpdateManager(@NonNull Context context, @NonNull OkHttpClient client) {
		// own client: no shared HTTP cache, no response rewriting
		OkHttpClient.Builder builder = client.newBuilder().cache(null);
		builder.networkInterceptors().clear();
		this.client = builder.build();
		// never chosen yet: on for a fresh install, off for people updating, so an update doesn't
		// start showing popups they didn't ask for. Saved, so it's decided once.
		if (!store.containsKey(KEY_AUTO)) store.encode(KEY_AUTO, isFreshInstall(context));
	}

	/** Never updated: installed as this version. */
	private static boolean isFreshInstall(@NonNull Context context) {
		try {
			PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
			return info.firstInstallTime == info.lastUpdateTime;
		} catch (PackageManager.NameNotFoundException e) {
			return false;
		}
	}

	/**
	 * False in F-Droid's builds: F-Droid signs them with its own key and updates them itself, so a
	 * GitHub release couldn't install over them.
	 */
	public static boolean available() {
		return BuildConfig.GITHUB_UPDATES;
	}

	public boolean autoCheckEnabled() {
		return store.decodeBool(KEY_AUTO, false);
	}

	public void setAutoCheck(boolean enabled) {
		store.encode(KEY_AUTO, enabled);
	}

	/** Offer pre-releases too. Off by default. */
	public boolean prereleasesEnabled() {
		return store.decodeBool(KEY_PRERELEASES, false);
	}

	public void setPrereleases(boolean enabled) {
		store.encode(KEY_PRERELEASES, enabled);
	}

	/** Quiet check 5 s after start, only shows up if there's an update. */
	public void checkOnStart(@NonNull Activity activity) {
		deleteOldDownloads(activity);
		if (!available() || !autoCheckEnabled()) return;
		new Handler(Looper.getMainLooper()).postDelayed(() -> {
			if (!activity.isFinishing() && !activity.isDestroyed() && autoCheckEnabled()) check(activity, false);
		}, START_DELAY_MS);
	}

	/** Manual check, also says "up to date" and errors. */
	public void check(@NonNull Activity activity, boolean manual) {
		if (!available()) return;
		if (manual) Toast.makeText(activity, R.string.update_checking, Toast.LENGTH_SHORT).show();
		executor.execute(() -> {
			Release release;
			try {
				release = fetchLatest();
			} catch (IOException | RuntimeException e) {
				if (manual) runOnUi(activity, () ->
								Toast.makeText(activity, R.string.update_check_failed, Toast.LENGTH_LONG).show());
				return;
			}
			String current = currentVersion(activity);
			boolean newer = release != null && isNewer(release.tag(), current);
			runOnUi(activity, () -> {
				if (!newer) {
					if (manual) Toast.makeText(activity,
									activity.getString(R.string.update_none, current), Toast.LENGTH_LONG).show();
				} else if (manual || !isSnoozed(release.tag())) {
					showOffer(activity, release, current);
				}
			});
		});
	}

	private boolean isSnoozed(String tag) {
		return tag.equals(store.decodeString(KEY_SNOOZED_TAG, null))
						&& System.currentTimeMillis() < store.decodeLong(KEY_SNOOZED_UNTIL, 0L);
	}

	@Nullable
	private Release fetchLatest() throws IOException {
		if (!prereleasesEnabled()) {
			JsonElement json = get(LATEST_URL);
			return json.isJsonObject() ? parseRelease(json.getAsJsonObject()) : null;
		}
		JsonElement json = get(RELEASES_URL);
		if (!json.isJsonArray()) return null;
		Release newest = null;
		for (JsonElement element : json.getAsJsonArray()) {
			if (!element.isJsonObject()) continue;
			Release release = parseRelease(element.getAsJsonObject());
			if (release != null && (newest == null || isNewer(release.tag(), newest.tag()))) newest = release;
		}
		return newest;
	}

	@NonNull
	private JsonElement get(@NonNull String url) throws IOException {
		Request request = new Request.Builder().url(url)
						.header("Accept", "application/vnd.github+json")
						.header("User-Agent", "TestTube")
						.build();
		try (Response response = client.newCall(request).execute()) {
			ResponseBody body = response.body();
			if (!response.isSuccessful() || body == null) throw new IOException("HTTP " + response.code());
			return JsonParser.parseReader(new InputStreamReader(body.byteStream(), StandardCharsets.UTF_8));
		}
	}

	/** A release with TestTube's APK on it; one without isn't announced. */
	@Nullable
	private static Release parseRelease(@NonNull JsonObject json) {
		if (json.has("draft") && json.get("draft").getAsBoolean()) return null;
		boolean prerelease = json.has("prerelease") && json.get("prerelease").getAsBoolean();
		String tag = string(json, "tag_name");
		if (tag.isEmpty()) return null;
		JsonArray assets = json.has("assets") && json.get("assets").isJsonArray()
						? json.getAsJsonArray("assets") : new JsonArray();
		for (JsonElement element : assets) {
			if (!element.isJsonObject()) continue;
			JsonObject asset = element.getAsJsonObject();
			if (isTestTubeApk(string(asset, "name"))
							&& string(asset, "browser_download_url").startsWith(DOWNLOAD_PREFIX)) {
				return new Release(tag, string(json, "body").trim(), prerelease);
			}
		}
		return null;
	}

	/**
	 * Release file is TestTube's APK: testtube3.0.4.apk. Releases also carry a copy named
	 * testtubeplus3.0.4.apk for installs from when TestTube+ was separate, whose updater looks for
	 * that name.
	 */
	static boolean isTestTubeApk(@NonNull String name) {
		String prefix = APK_PREFIX;
		return name.length() > prefix.length() + 4
						&& name.startsWith(prefix)
						&& Character.isDigit(name.charAt(prefix.length()))
						&& name.endsWith(".apk")
						&& !name.endsWith("-debug.apk");
	}

	private static String string(JsonObject json, String key) {
		JsonElement element = json.get(key);
		return element == null || element.isJsonNull() ? "" : element.getAsString();
	}

	private static String currentVersion(Activity activity) {
		try {
			String name = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
			return name == null ? "" : name;
		} catch (PackageManager.NameNotFoundException e) {
			return "";
		}
	}

	/**
	 * Numeric compare, so "v1.10.0" beats "v1.9.3". Pre-releases come before their release:
	 * "v2.1.1-beta1" < "v2.1.1-beta2" < "v2.1.1".
	 */
	static boolean isNewer(String remote, String local) {
		Matcher a = VERSION.matcher(remote.trim());
		Matcher b = VERSION.matcher(local.trim());
		if (!a.matches() || !b.matches()) return false;
		int[] x = numbers(a.group(1));
		int[] y = numbers(b.group(1));
		for (int i = 0; i < Math.max(x.length, y.length); i++) {
			int p = i < x.length ? x[i] : 0;
			int q = i < y.length ? y[i] : 0;
			if (p != q) return p > q;
		}
		String remoteTag = a.group(2).trim();
		String localTag = b.group(2).trim();
		if (remoteTag.isEmpty() || localTag.isEmpty()) return remoteTag.isEmpty() && !localTag.isEmpty();
		Matcher remoteNumber = TRAILING_NUMBER.matcher(remoteTag);
		Matcher localNumber = TRAILING_NUMBER.matcher(localTag);
		boolean remoteHasNumber = remoteNumber.find();
		boolean localHasNumber = localNumber.find();
		String remoteName = remoteHasNumber ? remoteTag.substring(0, remoteNumber.start()) : remoteTag;
		String localName = localHasNumber ? localTag.substring(0, localNumber.start()) : localTag;
		int byName = remoteName.compareToIgnoreCase(localName);
		if (byName != 0) return byName > 0;
		long remoteCount = remoteHasNumber ? parseLong(remoteNumber.group(1)) : 0;
		long localCount = localHasNumber ? parseLong(localNumber.group(1)) : 0;
		return remoteCount > localCount;
	}

	private static long parseLong(@NonNull String digits) {
		try {
			return Long.parseLong(digits);
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	private static int[] numbers(String core) {
		String[] parts = core.split("\\.");
		int[] out = new int[parts.length];
		for (int i = 0; i < parts.length; i++) {
			try {
				out[i] = parts[i].isEmpty() ? 0 : Integer.parseInt(parts[i]);
			} catch (NumberFormatException e) {
				out[i] = 0;
			}
		}
		return out;
	}

	private void showOffer(Activity activity, Release release, String current) {
		if (activity.isFinishing() || activity.isDestroyed()) return;
		String notes = release.notes().length() > NOTES_LIMIT
						? release.notes().substring(0, NOTES_LIMIT) + "…" : release.notes();
		String message = activity.getString(R.string.update_message, release.tag(), current)
						+ (notes.isEmpty() ? "" : "\n\n" + notes);
		Dialogs.builder(activity)
						.setTitle(release.prerelease() ? R.string.update_title_prerelease : R.string.update_title)
						.setMessage(message)
						.setPositiveButton(R.string.update_action, (d, w) -> openReleasePage(activity, release))
						.setNegativeButton(R.string.update_later, (d, w) -> {
							store.encode(KEY_SNOOZED_TAG, release.tag());
							store.encode(KEY_SNOOZED_UNTIL, System.currentTimeMillis() + SNOOZE_MS);
						})
						.show();
	}

	/** The release's GitHub page in the browser, where the APK is. */
	private static void openReleasePage(Activity activity, Release release) {
		String url = RELEASE_PAGE_PREFIX + Uri.encode(release.tag());
		try {
			activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
							.addCategory(Intent.CATEGORY_BROWSABLE));
		} catch (ActivityNotFoundException e) {
			// no browser: at least show where to get it
			Toast.makeText(activity, url, Toast.LENGTH_LONG).show();
		}
	}

	/** APKs older versions left in the cache. */
	private void deleteOldDownloads(Activity activity) {
		File dir = new File(activity.getCacheDir(), OLD_UPDATE_DIR);
		if (!dir.exists()) return;
		executor.execute(() -> {
			File[] files = dir.listFiles();
			if (files != null) {
				for (File file : files) {
					//noinspection ResultOfMethodCallIgnored
					file.delete();
				}
			}
			//noinspection ResultOfMethodCallIgnored
			dir.delete();
		});
	}

	private static void runOnUi(Activity activity, Runnable task) {
		activity.runOnUiThread(task);
	}
}
