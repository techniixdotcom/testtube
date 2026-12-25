package com.testtube.app.debug;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class DebugLog {
	private static final String TAG = "DebugLog";
	private static final String FILE_DIR = "debug";
	private static final String FILE_NAME = "testtube-debug-log.txt";
	private static final String NOTICE_TAG = "TestTubeEvent";
	private static final int MAX_LINES = 6000;
	private static final int MAX_COPY_CHARS = 200_000;
	private static final int MAX_NOTICES = 60;
	private static final int MAX_NOTICE_CHARS = 110;
	private static final long SAME_NOTICE_MS = 5_000L;
	private static final long TOAST_GAP_MS = 2_500L;
	private static final Pattern PROBLEM = Pattern.compile("^\\S+ \\S+ ([WE])/([^(]+?)\\s*\\(\\s*\\d+\\): (.*)$");
	private static final Pattern PLAYER_POSITION = Pattern.compile(
					"eventTime=[\\d.]+, mediaPos=[\\d.]+, window=\\d+(?:, period=\\d+)?(?:, )?");
	private static final Pattern THROWABLE = Pattern.compile("^[\\w.$]+(?:Exception|Error)(?:: (.*))?$");
	private static final Set<String> OWN_TAGS = Set.of("AiChannelList", "AppGraph", "AvatarCache", "ChannelFeeds",
					"DebugLog", "DownloadService", "DownloaderImpl", "ErrorDialog", "ExternalSources", "FeedClient",
					"MainActivity", "NativeAuth", "NetworkWatcher", "Originals", "PlaybackService", "RequestPacer",
					"ShortsFeed", "SiteSources", "SkipWarmer", "SoundCloudOpener", "SoundCloudReader", "SpotifyOpener",
					"SponsorBlockManager", "StreamIOUtils", "StreamPreloader", "TestTubePlayback", "TvSuggestions",
					"VideoLengths", "YoutubeCookies", "YoutubeSearch");
	private static final Set<String> ERROR_TAGS = Set.of("AndroidRuntime", "EventLogger", "ExoPlayerImplInternal",
					"MediaCodecAudioRenderer", "MediaCodecVideoRenderer", "System.err");
	private static final ArrayDeque<String> LINES = new ArrayDeque<>();
	private static final ArrayDeque<String> NOTICES = new ArrayDeque<>();
	private static final Handler MAIN = new Handler(Looper.getMainLooper());
	private static volatile boolean enabled;
	private static volatile Context app;
	private static long version;
	private static String lastNotice;
	private static long lastNoticeAt;
	private static String reportedTag;
	private static boolean reportedNow;
	private static long lastToastAt;
	private static volatile boolean alert;
	private static volatile Runnable indicator;
	private static final Object FILE_LOCK = new Object();
	private static File logFile;
	private static Writer logWriter;

	private DebugLog() {
	}

	static void start(@NonNull Context context) {
		if (enabled) return;
		enabled = true;
		app = context.getApplicationContext();
		openFile(new File(new File(app.getFilesDir(), FILE_DIR), FILE_NAME));
		append("==== Session started " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date())
						+ " ====", true);
		Thread reader = new Thread(DebugLog::read, "testtube-debug-log");
		reader.setDaemon(true);
		reader.setPriority(Thread.MIN_PRIORITY);
		reader.start();
	}

	static boolean enabled() {
		return enabled;
	}

	static long version() {
		synchronized (LINES) {
			return version;
		}
	}

	static void clear() {
		synchronized (LINES) {
			LINES.clear();
			NOTICES.clear();
			version++;
		}
		synchronized (FILE_LOCK) {
			File file = logFile;
			closeFile();
			if (file != null) {
				if (!file.delete()) Log.d(TAG, "the log file was already gone");
				openFile(file);
			}
		}
		acknowledge();
	}

	@Nullable
	static File file() {
		synchronized (FILE_LOCK) {
			if (logWriter != null) {
				try {
					logWriter.flush();
				} catch (IOException e) {
					closeFile();
				}
			}
			return logFile != null && logFile.isFile() ? logFile : null;
		}
	}

	private static void openFile(@NonNull File file) {
		synchronized (FILE_LOCK) {
			logFile = file;
			File folder = file.getParentFile();
			if (folder != null && !folder.isDirectory() && !folder.mkdirs()) return;
			try {
				logWriter = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file, true),
								StandardCharsets.UTF_8));
			} catch (IOException e) {
				logWriter = null;
			}
		}
	}

	private static void closeFile() {
		synchronized (FILE_LOCK) {
			if (logWriter == null) return;
			try {
				logWriter.close();
			} catch (IOException e) {
				Log.d(TAG, "closing the log file failed");
			}
			logWriter = null;
		}
	}

	private static void append(@NonNull String line, boolean flush) {
		synchronized (FILE_LOCK) {
			if (logWriter == null) return;
			try {
				logWriter.write(line);
				logWriter.write('\n');
				if (flush) logWriter.flush();
			} catch (IOException e) {
				closeFile();
			}
		}
	}

	static boolean alert() {
		return alert;
	}

	static void acknowledge() {
		alert = false;
		MAIN.post(DebugLog::refreshIndicator);
	}

	static void setIndicator(@NonNull Runnable refresh) {
		indicator = refresh;
	}

	static void clearIndicator(@NonNull Runnable refresh) {
		if (indicator == refresh) indicator = null;
	}

	private static void refreshIndicator() {
		Runnable refresh = indicator;
		if (refresh != null) refresh.run();
	}

	static void notice(@NonNull String message) {
		Context context = app;
		if (!enabled || context == null) return;
		if (record(message)) Log.w(NOTICE_TAG, message);
	}

	private static boolean record(@NonNull String message) {
		Context context = app;
		if (context == null) return false;
		long now = SystemClock.elapsedRealtime();
		boolean toast;
		synchronized (LINES) {
			if (message.equals(lastNotice) && now - lastNoticeAt < SAME_NOTICE_MS) return false;
			lastNotice = message;
			lastNoticeAt = now;
			if (NOTICES.size() >= MAX_NOTICES) NOTICES.removeFirst();
			String notice = new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date()) + "  " + message;
			NOTICES.addLast(notice);
			append("==== Event " + notice + " ====", true);
			version++;
			toast = now - lastToastAt >= TOAST_GAP_MS;
			if (toast) lastToastAt = now;
		}
		alert = true;
		MAIN.post(DebugLog::refreshIndicator);
		if (toast) MAIN.post(() -> Toast.makeText(context, message, Toast.LENGTH_LONG).show());
		return true;
	}

	private static void watch(@NonNull String line) {
		Matcher problem = PROBLEM.matcher(line);
		if (!problem.matches()) return;
		String tag = problem.group(2);
		String message = problem.group(3);
		if (message.isEmpty() || Character.isWhitespace(message.charAt(0)) || message.startsWith("at ")
						|| message.startsWith("Caused by") || message.startsWith("]")) {
			return;
		}
		boolean ours = OWN_TAGS.contains(tag) || "E".equals(problem.group(1)) && ERROR_TAGS.contains(tag);
		if (!ours) return;
		Matcher thrown = THROWABLE.matcher(message);
		if (thrown.matches() && tag.equals(reportedTag)) {
			reportedTag = null;
			if (reportedNow) explain(thrown.group(1));
			return;
		}
		String text = tag + ": " + PLAYER_POSITION.matcher(message).replaceFirst("");
		reportedNow = record(text.length() > MAX_NOTICE_CHARS ? text.substring(0, MAX_NOTICE_CHARS) : text);
		reportedTag = tag;
	}

	private static void explain(@Nullable String detail) {
		String reason = detail;
		for (Matcher nested = reason == null ? null : THROWABLE.matcher(reason);
						nested != null && nested.matches() && nested.group(1) != null;
						nested = THROWABLE.matcher(reason)) {
			reason = nested.group(1);
		}
		if (reason == null || reason.isEmpty()) return;
		synchronized (LINES) {
			String last = NOTICES.pollLast();
			if (last == null) return;
			String text = last + " (" + reason + ")";
			NOTICES.addLast(text.length() > MAX_NOTICE_CHARS ? text.substring(0, MAX_NOTICE_CHARS) : text);
			version++;
		}
	}

	@NonNull
	static String notices() {
		StringBuilder text = new StringBuilder();
		synchronized (LINES) {
			for (String notice : NOTICES) text.append(notice).append('\n');
		}
		return text.toString();
	}

	@NonNull
	static String tail(int maxLines) {
		StringBuilder text = new StringBuilder();
		synchronized (LINES) {
			int skip = Math.max(0, LINES.size() - maxLines);
			Iterator<String> lines = LINES.iterator();
			while (lines.hasNext()) {
				String line = lines.next();
				if (skip-- > 0) continue;
				text.append(line).append('\n');
			}
		}
		return text.length() > MAX_COPY_CHARS ? text.substring(text.length() - MAX_COPY_CHARS) : text.toString();
	}

	private static void read() {
		java.lang.Process logcat = null;
		try {
			logcat = new ProcessBuilder("logcat", "-v", "time", "--pid=" + Process.myPid())
							.redirectErrorStream(true)
							.start();
			try (BufferedReader reader = new BufferedReader(
							new InputStreamReader(logcat.getInputStream(), StandardCharsets.UTF_8))) {
				String line;
				while ((line = reader.readLine()) != null) {
					append(line, !reader.ready());
					synchronized (LINES) {
						if (LINES.size() >= MAX_LINES) LINES.removeFirst();
						LINES.addLast(line);
						version++;
					}
					watch(line);
				}
			}
		} catch (IOException | RuntimeException e) {
			Log.w(TAG, "the live log stopped", e);
		} finally {
			if (logcat != null) logcat.destroy();
		}
	}
}
