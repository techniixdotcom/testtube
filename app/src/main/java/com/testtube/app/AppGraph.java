package com.testtube.app;

import android.app.Activity;
import android.app.Application;
import android.app.NotificationManager;
import android.app.usage.StorageStatsManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.os.storage.StorageManager;
import android.util.Log;
import android.webkit.CookieManager;
import android.webkit.WebView;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.cache.SimpleCache;

import com.bumptech.glide.Glide;
import com.google.gson.Gson;
import com.tencent.mmkv.MMKV;
import com.testtube.app.downloader.core.StreamDownloader;
import com.testtube.app.downloader.core.TestTubeDownloader;
import com.testtube.app.downloader.core.history.DownloadHistoryRepository;
import com.testtube.app.downloader.core.impl.StreamDownloaderImpl;
import com.testtube.app.downloader.core.impl.TestTubeDownloaderImpl;
import com.testtube.app.extractor.AvatarCache;
import com.testtube.app.extractor.DownloaderImpl;
import com.testtube.app.extractor.ExtractionSessionScope;
import com.testtube.app.extractor.CommentClient;
import com.testtube.app.extractor.FeedClient;
import com.testtube.app.extractor.InfoCache;
import com.testtube.app.extractor.NativeAuth;
import com.testtube.app.extractor.Originals;
import com.testtube.app.extractor.PageSource;
import com.testtube.app.extractor.PlayerFunctionStore;
import com.testtube.app.extractor.PlaylistSource;
import com.testtube.app.extractor.VideoLengths;
import com.testtube.app.extractor.YoutubeExtractor;
import com.testtube.app.extractor.potoken.PoTokenBridge;
import com.testtube.app.extractor.potoken.PoTokenCoordinator;
import com.testtube.app.extractor.potoken.PoTokenHost;
import com.testtube.app.extractor.potoken.TestTubePoTokenProvider;
import com.testtube.app.filter.AiChannelList;
import com.testtube.app.filter.ContentFilters;
import com.testtube.app.history.WatchHistory;
import com.testtube.app.player.PlayerStateStore;
import com.testtube.app.player.common.DecoderSupport;
import com.testtube.app.player.common.PlayerPreferences;
import com.testtube.app.player.engine.VideoCacheEvictor;
import com.testtube.app.player.engine.datasource.StreamHttp;
import com.testtube.app.player.queue.QueueRepository;
import com.testtube.app.player.sponsor.SponsorBlockManager;
import com.testtube.app.util.Json;
import com.testtube.app.util.NetworkWatcher;
import com.testtube.app.util.Threads;

import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager;
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;
import org.schabi.newpipe.extractor.utils.NativeJavaScript;

import okhttp3.Cache;
import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

@UnstableApi
public final class AppGraph {
	private static final String PLAYER_DIR = "player";
	private static final String OKHTTP_DIR = "okhttp";
	private static final String WEBVIEW_DIR = "WebView";
	private static final String WIPE_DIR = ".wipe";
	private static final String WIPED_PLAYER_SUFFIX = "-" + PLAYER_DIR;
	private static final String[] OKHTTP_JOURNALS = {"journal", "journal.bkp"};
	private static final Set<String> SELF_MANAGED_CACHES = Set.of(PLAYER_DIR, OKHTTP_DIR, TestTubeGlideModule.CACHE_DIR, WEBVIEW_DIR, WIPE_DIR);
	private static final long EXIT_RETRY_MS = 100L;
	private static final int EXIT_RETRIES = 30;
	private static final long BLOCK_BYTES = 4096L;
	private static final long BUDGET_CHECK_MS = 60_000L;
	private static final String KEY_CLIENT_VERSION = "web_client_version";
	private static final String KEY_CLIENT_VERSION_AT = "web_client_version_at";
	private static final long CLIENT_VERSION_MAX_AGE_MS = 3L * 24 * 60 * 60 * 1000;
	private static final String[] WARM_HOSTS = {"www.youtube.com", "youtubei.googleapis.com", "i.ytimg.com"};

	@NonNull
	private final Context context;
	private OkHttpClient okHttpClient;
	private Executor executor;
	private MMKV mmkv;
	private SimpleCache simpleCache;
	private StandaloneDatabaseProvider databaseProvider;
	private VideoCacheEvictor cacheEvictor;
	private WatchHistory watchHistory;
	private DownloadHistoryRepository downloadHistory;
	private StreamDownloader streamDownloader;
	private TestTubeDownloader downloader;
	private PoTokenBridge poTokenBridge;
	private PoTokenHost poTokenHost;
	private PoTokenCoordinator poTokenCoordinator;
	private final AtomicBoolean warmedUp = new AtomicBoolean();
	private TestTubePoTokenProvider poTokenProvider;
	private ExtractionSessionScope extractionSessionScope;
	private DownloaderImpl extractorDownloader;
	private NativeAuth nativeAuth;
	private FeedClient feedClient;
	@Nullable
	private CommentClient commentClient;
	private PlaylistSource playlistSource;
	private PageSource pageSource;
	private InfoCache infoCache;
	private YoutubeExtractor youtubeExtractor;
	private PlayerStateStore playerStateStore;
	private QueueRepository queueRepository;
	private PlayerPreferences playerPreferences;
	private NetworkWatcher networkWatcher;
	private SponsorBlockManager sponsorBlockManager;
	private ContentFilters contentFilters;
	private AiChannelList aiChannelList;
	@NonNull
	private final Handler mainHandler = new Handler(Looper.getMainLooper());
	private int wipeCount;
	private final AtomicLong lastBudgetCheck = new AtomicLong(Long.MIN_VALUE / 2);
	private final AtomicBoolean budgetCheckWanted = new AtomicBoolean();
	private final AtomicBoolean budgetCheckRunning = new AtomicBoolean();
	private int liveScreens;
	private int openedScreens;

	AppGraph(@NonNull Context context) {
		this.context = context.getApplicationContext();
	}

	// ---- Core services --------------------------------------------------------------------------
	@NonNull
	public static AppGraph of(@NonNull Context context) {
		return ((App) context.getApplicationContext()).graph();
	}

	@NonNull
	public Context context() {
		return context;
	}

	@NonNull
	public synchronized OkHttpClient okHttpClient() {
		if (okHttpClient == null) {
			Dispatcher dispatcher = new Dispatcher();
			dispatcher.setMaxRequests(128);
			dispatcher.setMaxRequestsPerHost(24);
			okHttpClient = new OkHttpClient.Builder()
							.cache(new Cache(new File(context.getCacheDir(), OKHTTP_DIR), AppSettings.cacheSize().httpBytes()))
							.dispatcher(dispatcher)
							.retryOnConnectionFailure(true)
							.connectTimeout(20L, TimeUnit.SECONDS)
							.writeTimeout(30L, TimeUnit.SECONDS)
							.readTimeout(45L, TimeUnit.SECONDS)
							.connectionPool(new ConnectionPool(24, 10L, TimeUnit.MINUTES))
							.build();
		}
		return okHttpClient;
	}

	public void warmUp() {
		if (!warmedUp.compareAndSet(false, true)) return;
		Executor background = executor();
		OkHttpClient client = okHttpClient();
		for (String host : WARM_HOSTS) {
			background.execute(() -> {
				Request request = new Request.Builder().url("https://" + host + "/generate_204").head().build();
				try (Response ignored = client.newCall(request).execute()) {
				} catch (IOException | RuntimeException offline) {
				}
			});
		}
		background.execute(this::refreshClientVersion);
		background.execute(() -> {
			youtubeExtractor();
			YoutubeJavaScriptPlayerManager.warmUp();
		});
		background.execute(() -> poTokenCoordinator().warmUp());
		background.execute(() -> StreamHttp.warmUp(context));
		background.execute(DecoderSupport::load);
	}

	@NonNull
	public synchronized Executor executor() {
		if (executor == null) executor = Threads.fixed("testtube-worker", 6);
		return executor;
	}

	@NonNull
	public Gson gson() {
		return Json.GSON;
	}

	@NonNull
	public synchronized MMKV mmkv() {
		if (mmkv == null) mmkv = MMKV.defaultMMKV();
		return mmkv;
	}

	@NonNull
	private synchronized StandaloneDatabaseProvider databaseProvider() {
		if (databaseProvider == null) databaseProvider = new StandaloneDatabaseProvider(context);
		return databaseProvider;
	}

	@NonNull
	public synchronized SimpleCache simpleCache() {
		if (simpleCache == null) {
			long guess = CacheBudget.videoBytes(AppSettings.cacheSize().totalBytes, 0L, 0L,
							context.getCacheDir().getUsableSpace());
			cacheEvictor = new VideoCacheEvictor(guess, () -> checkCacheBudget(false));
			simpleCache = new SimpleCache(new File(context.getCacheDir(), PLAYER_DIR), cacheEvictor,
							databaseProvider());
			checkCacheBudget(true);
		}
		return simpleCache;
	}

	// ---- Cache budget ---------------------------------------------------------------------------
	private void checkCacheBudget(boolean now) {
		long time = SystemClock.elapsedRealtime();
		if (!now && time - lastBudgetCheck.get() < BUDGET_CHECK_MS) return;
		lastBudgetCheck.set(time);
		budgetCheckWanted.set(true);
		if (!budgetCheckRunning.compareAndSet(false, true)) return;
		try {
			executor().execute(this::runBudgetChecks);
		} catch (RuntimeException rejected) {
			budgetCheckRunning.set(false);
		}
	}

	@WorkerThread
	private void runBudgetChecks() {
		do {
			try {
				while (budgetCheckWanted.getAndSet(false)) {
					try {
						applyCacheBudget();
					} catch (RuntimeException e) {
						Log.w("AppGraph", "could not check the cache size", e);
					}
				}
			} finally {
				budgetCheckRunning.set(false);
			}
		} while (budgetCheckWanted.get() && budgetCheckRunning.compareAndSet(false, true));
	}

	@WorkerThread
	private void applyCacheBudget() {
		SimpleCache cache;
		VideoCacheEvictor evictor;
		synchronized (this) {
			cache = simpleCache;
			evictor = cacheEvictor;
		}
		if (cache == null || evictor == null) return;
		AppSettings.CacheSize size = AppSettings.cacheSize();
		File dir = context.getCacheDir();
		long total = cacheSize();
		long video = allocatedSize(new File(dir, PLAYER_DIR));
		long pictures = allocatedSize(new File(dir, TestTubeGlideModule.CACHE_DIR));
		long http = allocatedSize(new File(dir, OKHTTP_DIR));
		long web = allocatedSize(new File(dir, WEBVIEW_DIR));
		if (web > size.webViewBytes()) mainHandler.post(this::clearWebViewCache);
		long unmanaged = Math.max(0L, total - video - Math.min(pictures, size.imageBytes())
						- Math.min(http, size.httpBytes()) - Math.min(web, size.webViewBytes()));
		evictor.setMaxBytes(cache, CacheBudget.videoBytes(size.totalBytes, unmanaged, video, dir.getUsableSpace()));
	}

	// ---- Screen tracking ------------------------------------------------------------------------
	@NonNull
	Application.ActivityLifecycleCallbacks screenTracker() {
		return new Application.ActivityLifecycleCallbacks() {
			@Override
			public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
				liveScreens++;
				openedScreens++;
			}

			@Override
			public void onActivityStarted(@NonNull Activity activity) {
			}

			@Override
			public void onActivityResumed(@NonNull Activity activity) {
			}

			@Override
			public void onActivityPaused(@NonNull Activity activity) {
			}

			@Override
			public void onActivityStopped(@NonNull Activity activity) {
			}

			@Override
			public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
			}

			@Override
			public void onActivityDestroyed(@NonNull Activity activity) {
				if (liveScreens > 0) liveScreens--;
			}
		};
	}

	// ---- Cache usage and cleanup ----------------------------------------------------------------
	public record CacheUsage(long total, long video, long pictures) {
		public long other() {
			return Math.max(0L, total - video - pictures);
		}
	}

	@WorkerThread
	@NonNull
	public CacheUsage cacheUsage() {
		long total = cacheSize();
		File cache = context.getCacheDir();
		long video = Math.min(total, allocatedSize(new File(cache, PLAYER_DIR)));
		long pictures = Math.min(total - video, allocatedSize(new File(cache, TestTubeGlideModule.CACHE_DIR)));
		return new CacheUsage(total, video, pictures);
	}

	@WorkerThread
	public long cacheSize() {
		try {
			StorageStatsManager stats = context.getSystemService(StorageStatsManager.class);
			StorageManager storage = context.getSystemService(StorageManager.class);
			if (stats != null && storage != null) {
				UUID volume = storage.getUuidForPath(context.getCacheDir());
				return stats.queryStatsForPackage(volume, context.getPackageName(), Process.myUserHandle()).getCacheBytes();
			}
		} catch (IOException | PackageManager.NameNotFoundException | RuntimeException e) {
			Log.w("AppGraph", "Android could not tell the cache size, counting it here", e);
		}
		long total = allocatedSize(context.getCacheDir()) - BLOCK_BYTES + allocatedSize(context.getCodeCacheDir()) - BLOCK_BYTES;
		File[] external = externalCacheDirs();
		for (File dir : external) total += allocatedSize(dir) - BLOCK_BYTES;
		return Math.max(0, total);
	}

	public void clearHistoryAndQueue() {
		watchHistory().clear();
		queueRepository().clear();
		contentFilters().clearWatched();
		playerPreferences().clearPlayed();
	}

	@MainThread
	public void clearMainThreadCaches() {
		clearWebViewCache();
		Glide.get(context).clearMemory();
	}

	@MainThread
	private void clearWebViewCache() {
		try {
			WebView web = new WebView(context);
			web.clearCache(true);
			web.destroy();
		} catch (RuntimeException e) {
		}
	}

	@MainThread
	public void wipeCacheOnStart() {
		File cacheDir = context.getCacheDir();
		File wipe = new File(cacheDir, WIPE_DIR);
		boolean clearAll = AppSettings.clearCacheOnExit();
		if (clearAll) {
			File[] files = cacheDir.listFiles();
			if (files != null) {
				for (File file : files) {
					if (WIPE_DIR.equals(file.getName())) continue;
					moveToWipe(file, wipe);
				}
			}
			File[] codeCache = context.getCodeCacheDir().listFiles();
			if (codeCache != null) {
				for (File file : codeCache) moveToWipe(file, wipe);
			}
		} else {
			File okhttp = new File(cacheDir, OKHTTP_DIR);
			if (okhttp.isDirectory() && !hasOkHttpJournal(okhttp)) moveToWipe(okhttp, wipe);
		}
		if (clearAll && AppSettings.clearHistoryWithCache()) clearHistoryAndQueue();
		if (!clearAll && !wipe.exists()) return;
		executor().execute(() -> {
			deleteWipe(wipe);
			if (clearAll) deleteExternalCaches();
		});
	}

	private static boolean hasOkHttpJournal(@NonNull File dir) {
		for (String name : OKHTTP_JOURNALS) {
			if (new File(dir, name).exists()) return true;
		}
		return false;
	}

	@MainThread
	private void moveToWipe(@NonNull File file, @NonNull File wipe) {
		if (!wipe.isDirectory() && !wipe.mkdirs() && !wipe.isDirectory()) {
			Log.w("AppGraph", "could not create " + wipe);
			return;
		}
		File target = new File(wipe, System.currentTimeMillis() + "-" + (wipeCount++) + "-" + file.getName());
		if (!file.renameTo(target)) Log.w("AppGraph", "could not move " + file + " aside");
	}

	private void deleteWipe(@NonNull File wipe) {
		File[] files = wipe.listFiles();
		if (files != null) {
			for (File file : files) {
				if (file.isDirectory() && file.getName().endsWith(WIPED_PLAYER_SUFFIX)) {
					deleteVideoCache(file);
				}
				deleteRecursively(file);
			}
		}
		deleteRecursively(wipe);
	}

	private void deleteVideoCache(@NonNull File dir) {
		try {
			SimpleCache.delete(dir, databaseProvider());
		} catch (RuntimeException e) {
			Log.w("AppGraph", "could not delete the video cache's index", e);
		}
	}

	@NonNull
	private File[] externalCacheDirs() {
		try {
			File[] dirs = context.getExternalCacheDirs();
			if (dirs == null) return new File[0];
			List<File> present = new ArrayList<>();
			for (File dir : dirs) {
				if (dir != null) present.add(dir);
			}
			return present.toArray(new File[0]);
		} catch (RuntimeException e) {
			return new File[0];
		}
	}

	private void deleteExternalCaches() {
		for (File dir : externalCacheDirs()) deleteChildren(dir);
	}

	@MainThread
	public void clearCachesOnExit(@Nullable Runnable done) {
		int openedAtExit = openedScreens;
		try {
			clearMainThreadCaches();
		} catch (RuntimeException e) {
			Log.w("AppGraph", "could not clear the in-memory caches", e);
		}
		try {
			if (AppSettings.clearHistoryWithCache()) clearHistoryAndQueue();
		} catch (RuntimeException e) {
			Log.w("AppGraph", "could not clear the history and queue", e);
		}
		executor().execute(() -> {
			try {
				clearCaches();
			} catch (RuntimeException e) {
				Log.w("AppGraph", "could not clear the cache on exit", e);
			} finally {
				mainHandler.post(() -> {
					try {
						if (done != null) done.run();
					} finally {
						endProcessWhenClosed(openedAtExit, EXIT_RETRIES);
					}
				});
			}
		});
	}

	@MainThread
	private void endProcessWhenClosed(int openedAtExit, int retriesLeft) {
		if (openedScreens != openedAtExit) return;
		if (downloadsInProgress()) return;
		if (liveScreens > 0 || backgroundBusy()) {
			if (retriesLeft > 0) {
				mainHandler.postDelayed(() -> endProcessWhenClosed(openedAtExit, retriesLeft - 1), EXIT_RETRY_MS);
				return;
			}
			if (liveScreens > 0) return;
		}
		try {
			wipeAll();
		} catch (RuntimeException e) {
			Log.w("AppGraph", "could not wipe the cache on exit", e);
		}
		try {
			CookieManager.getInstance().flush();
		} catch (RuntimeException e) {
		}
		NotificationManager notifications = context.getSystemService(NotificationManager.class);
		if (notifications != null) notifications.cancel(PlaybackService.NOTIFICATION_ID);
		Process.killProcess(Process.myPid());
	}

	private boolean backgroundBusy() {
		Executor current;
		synchronized (this) {
			current = executor;
		}
		return current instanceof ThreadPoolExecutor pool && (pool.getActiveCount() > 0 || !pool.getQueue().isEmpty());
	}

	@MainThread
	private void wipeAll() {
		File[] files = context.getCacheDir().listFiles();
		if (files != null) {
			for (File file : files) {
				String name = file.getName();
				if (PLAYER_DIR.equals(name)) {
					deleteVideoCache(file);
				} else if (WIPE_DIR.equals(name)) {
					deleteWipe(file);
				}
				deleteRecursively(file);
			}
		}
		deleteChildren(context.getCodeCacheDir());
		deleteExternalCaches();
	}

	@WorkerThread
	public void clearCaches() {
		SimpleCache video = simpleCache();
		for (String key : video.getKeys()) {
			try {
				video.removeResource(key);
			} catch (RuntimeException e) {
				Log.w("AppGraph", "could not remove cached video " + key, e);
			}
		}
		Cache http = okHttpClient().cache();
		if (http != null) {
			try {
				http.evictAll();
				http.flush();
				File okhttp = new File(context.getCacheDir(), OKHTTP_DIR);
				for (String name : OKHTTP_JOURNALS) {
					File journal = new File(okhttp, name);
					if (!journal.delete() && journal.exists()) Log.w("AppGraph", "could not delete " + journal);
				}
			} catch (IOException | RuntimeException e) {
				Log.w("AppGraph", "could not clear the HTTP cache", e);
			}
		}
		Glide.get(context).clearDiskCache();
		File[] files = context.getCacheDir().listFiles();
		if (files != null) {
			boolean downloading = downloadsInProgress();
			for (File file : files) {
				String name = file.getName();
				if (SELF_MANAGED_CACHES.contains(name)) continue;
				if (downloading && file.isFile() && name.endsWith(".tmp")) continue;
				deleteRecursively(file);
			}
		}
		deleteChildren(context.getCodeCacheDir());
		deleteExternalCaches();
	}

	private boolean downloadsInProgress() {
		TestTubeDownloader current;
		synchronized (this) {
			current = downloader;
		}
		return current != null && current.hasTasks();
	}

	private static long allocatedSize(@NonNull File file) {
		if (file.isFile()) return (file.length() + BLOCK_BYTES - 1) / BLOCK_BYTES * BLOCK_BYTES;
		if (!file.isDirectory()) return 0;
		long total = BLOCK_BYTES;
		File[] children = file.listFiles();
		if (children != null) {
			for (File child : children) total += allocatedSize(child);
		}
		return total;
	}

	private static void deleteChildren(@NonNull File dir) {
		File[] children = dir.listFiles();
		if (children == null) return;
		for (File child : children) deleteRecursively(child);
	}

	private static void deleteRecursively(@NonNull File file) {
		File[] children = file.isDirectory() ? file.listFiles() : null;
		if (children != null) {
			for (File child : children) deleteRecursively(child);
		}
		if (!file.delete() && file.exists()) Log.w("AppGraph", "could not delete " + file);
	}

	public void applyCacheSize() {
		checkCacheBudget(true);
	}

	// ---- History and downloads ------------------------------------------------------------------
	@NonNull
	private FeedClient.Taste historyTaste() {
		List<WatchHistory.Entry> entries = new ArrayList<>(watchHistory().entries());
		entries.sort((x, y) -> Long.compare(y.watchedAt(), x.watchedAt()));
		List<WatchHistory.Entry> recent = new ArrayList<>(entries.subList(0, Math.min(entries.size(), 30)));
		Collections.shuffle(recent);
		List<String> ids = new ArrayList<>();
		List<String> titles = new ArrayList<>();
		for (WatchHistory.Entry entry : recent) {
			if (ids.size() < 4) ids.add(entry.videoId());
			else if (titles.size() < 2 && entry.title() != null && !entry.title().isBlank()) titles.add(entry.title());
		}
		return new FeedClient.Taste(ids, titles);
	}

	public synchronized WatchHistory watchHistory() {
		if (watchHistory == null) watchHistory = new WatchHistory(gson());
		return watchHistory;
	}

	@NonNull
	public synchronized DownloadHistoryRepository downloadHistory() {
		if (downloadHistory == null) downloadHistory = new DownloadHistoryRepository(mmkv(), gson());
		return downloadHistory;
	}

	@NonNull
	public synchronized StreamDownloader streamDownloader() {
		if (streamDownloader == null) streamDownloader = new StreamDownloaderImpl(okHttpClient(), mmkv());
		return streamDownloader;
	}

	@NonNull
	public synchronized TestTubeDownloader downloader() {
		if (downloader == null) downloader = new TestTubeDownloaderImpl(context, streamDownloader());
		return downloader;
	}

	// ---- Extraction -----------------------------------------------------------------------------
	@NonNull
	public synchronized PoTokenBridge poTokenBridge() {
		if (poTokenBridge == null) poTokenBridge = new PoTokenBridge();
		return poTokenBridge;
	}

	@NonNull
	public synchronized PoTokenHost poTokenHost() {
		if (poTokenHost == null) poTokenHost = new PoTokenHost(context, poTokenBridge());
		return poTokenHost;
	}

	@NonNull
	public synchronized PoTokenCoordinator poTokenCoordinator() {
		if (poTokenCoordinator == null) {
			poTokenCoordinator = new PoTokenCoordinator(gson(), poTokenBridge(), poTokenHost(),
							extractionSessionScope(), okHttpClient());
		}
		return poTokenCoordinator;
	}

	@NonNull
	public synchronized TestTubePoTokenProvider poTokenProvider() {
		if (poTokenProvider == null) poTokenProvider = new TestTubePoTokenProvider(poTokenCoordinator());
		return poTokenProvider;
	}

	@NonNull
	public synchronized ExtractionSessionScope extractionSessionScope() {
		if (extractionSessionScope == null) extractionSessionScope = new ExtractionSessionScope();
		return extractionSessionScope;
	}

	@NonNull
	public synchronized DownloaderImpl extractorDownloader() {
		if (extractorDownloader == null) {
			extractorDownloader = new DownloaderImpl(okHttpClient(), extractionSessionScope());
			AiChannelList aiChannels = aiChannelList();
			extractorDownloader.setResponseListener(response -> {
				if (aiChannels.isEnabled()) aiChannels.learn(response);
			});
		}
		return extractorDownloader;
	}

	@NonNull
	public synchronized AiChannelList aiChannelList() {
		if (aiChannelList == null) {
			aiChannelList = new AiChannelList(mmkv(), okHttpClient(), executor(), context.getFilesDir());
		}
		return aiChannelList;
	}

	@NonNull
	public synchronized NativeAuth nativeAuth() {
		if (nativeAuth == null) nativeAuth = new NativeAuth(okHttpClient());
		return nativeAuth;
	}

	@NonNull
	public synchronized FeedClient feedClient() {
		if (feedClient == null) {
			youtubeExtractor();
			feedClient = new FeedClient(extractorDownloader(), nativeAuth(), executor());
			feedClient.setTaste(this::historyTaste);
			feedClient.setGeneralQueries(() -> Arrays.asList(context.getResources().getStringArray(R.array.discover_queries)));
			AvatarCache.get().setLoader(feedClient::channelAvatar);
			Originals.get().setLoader(feedClient::originals);
			VideoLengths.get().setSource(feedClient::channelLengths);
		}
		return feedClient;
	}

	@NonNull
	public synchronized CommentClient commentClient() {
		if (commentClient == null) {
			youtubeExtractor();
			commentClient = new CommentClient(extractorDownloader(), nativeAuth(), executor());
		}
		return commentClient;
	}

	@NonNull
	public synchronized PageSource pageSource() {
		if (pageSource == null) {
			youtubeExtractor();
			pageSource = new PageSource(extractorDownloader(), nativeAuth(), executor());
		}
		return pageSource;
	}

	@NonNull
	public synchronized PlaylistSource playlistSource() {
		if (playlistSource == null) {
			youtubeExtractor();
			playlistSource = new PlaylistSource(context, extractorDownloader(), nativeAuth(), executor());
		}
		return playlistSource;
	}

	@NonNull
	public synchronized InfoCache infoCache() {
		if (infoCache == null) infoCache = new InfoCache(mmkv(), gson());
		return infoCache;
	}

	@NonNull
	public synchronized YoutubeExtractor youtubeExtractor() {
		if (youtubeExtractor == null) {
			youtubeExtractor = new YoutubeExtractor(extractorDownloader(), poTokenProvider(), nativeAuth(),
							infoCache(), executor(), gson(), contentFilters());
			NativeJavaScript.setCacheDir(new File(context.getNoBackupFilesDir(), "quickjs").getAbsolutePath());
			YoutubeJavaScriptPlayerManager.setPersistentCache(new PlayerFunctionStore(context));
			String version = mmkv().decodeString(KEY_CLIENT_VERSION, null);
			if (version != null && System.currentTimeMillis() - mmkv().decodeLong(KEY_CLIENT_VERSION_AT, 0L) < CLIENT_VERSION_MAX_AGE_MS) {
				YoutubeParsingHelper.seedClientVersion(version);
			}
		}
		return youtubeExtractor;
	}

	@WorkerThread
	private void refreshClientVersion() {
		youtubeExtractor();
		YoutubeParsingHelper.refreshClientVersion();
		String version = YoutubeParsingHelper.getExtractedClientVersion();
		if (version != null) {
			mmkv().encode(KEY_CLIENT_VERSION, version);
			mmkv().encode(KEY_CLIENT_VERSION_AT, System.currentTimeMillis());
		}
	}

	// ---- Player and filters ---------------------------------------------------------------------
	@NonNull
	public synchronized PlayerStateStore playerStateStore() {
		if (playerStateStore == null) playerStateStore = new PlayerStateStore();
		return playerStateStore;
	}

	@NonNull
	public synchronized QueueRepository queueRepository() {
		if (queueRepository == null) queueRepository = new QueueRepository(mmkv(), gson());
		return queueRepository;
	}

	@NonNull
	public synchronized PlayerPreferences playerPreferences() {
		if (playerPreferences == null) {
			NetworkWatcher network = networkWatcher();
			playerPreferences = new PlayerPreferences(mmkv(), gson(), network::isMobile);
		}
		return playerPreferences;
	}

	@NonNull
	public synchronized NetworkWatcher networkWatcher() {
		if (networkWatcher == null) networkWatcher = new NetworkWatcher(context);
		return networkWatcher;
	}

	@NonNull
	public synchronized SponsorBlockManager sponsorBlockManager() {
		if (sponsorBlockManager == null) {
			sponsorBlockManager = new SponsorBlockManager(okHttpClient(), gson(), playerPreferences());
		}
		return sponsorBlockManager;
	}

	@NonNull
	public synchronized ContentFilters contentFilters() {
		if (contentFilters == null) contentFilters = new ContentFilters(mmkv(), gson(), aiChannelList());
		return contentFilters;
	}
}
