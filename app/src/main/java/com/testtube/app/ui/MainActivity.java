package com.testtube.app.ui;

import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.util.UnstableApi;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.tencent.mmkv.MMKV;
import com.testtube.app.AppGraph;
import com.testtube.app.AppSettings;
import com.testtube.app.Constant;
import com.testtube.app.PlaybackService;
import com.testtube.app.QuitReceiver;
import com.testtube.app.R;
import com.testtube.app.downloader.service.DownloadService;
import com.testtube.app.downloader.ui.DownloadDialog;
import com.testtube.app.downloader.ui.DownloadPermissionHost;
import com.testtube.app.downloader.ui.PlaylistDownloadDialog;
import com.testtube.app.downloader.ui.PlaylistDownloadItem;
import com.testtube.app.external.ExternalIds;
import com.testtube.app.extractor.FeedItem;
import com.testtube.app.extractor.LocalSubscriptions;
import com.testtube.app.extractor.PageSource;
import com.testtube.app.extractor.PlaybackDetails;
import com.testtube.app.extractor.VideoDetails;
import com.testtube.app.extractor.YoutubeExtractor;
import com.testtube.app.filter.AiChannelList;
import com.testtube.app.filter.ContentFilters;
import com.testtube.app.history.WatchHistory;
import com.testtube.app.links.ExtraLinks;
import com.testtube.app.links.LinkDefaults;
import com.testtube.app.links.LinkTarget;
import com.testtube.app.nav.MediaItemMenuPayload;
import com.testtube.app.nav.TabManager;
import com.testtube.app.player.TestTubePlayer;
import com.testtube.app.player.common.PlayerLoopMode;
import com.testtube.app.player.engine.ShortsEngine;
import com.testtube.app.player.queue.QueueItem;
import com.testtube.app.player.queue.QueueRepository;
import com.testtube.app.playlist.LocalPlaylists;
import com.testtube.app.ui.feed.NativeBrowser;
import com.testtube.app.ui.feed.PageScreen;
import com.testtube.app.ui.feed.ShortsScreen;
import com.testtube.app.ui.feed.WatchPanel;
import com.testtube.app.ui.library.LibraryScreen;
import com.testtube.app.ui.queue.QueueAdapter;
import com.testtube.app.ui.queue.QueueTouch;
import com.testtube.app.ui.widget.BlurTarget;
import com.testtube.app.ui.widget.GlassBackground;
import com.testtube.app.update.UpdateManager;
import com.testtube.app.util.CrashLog;
import com.testtube.app.util.DeviceUtils;
import com.testtube.app.util.PermissionUtils;
import com.testtube.app.util.ToastUtils;
import com.testtube.app.util.UrlUtils;
import com.testtube.app.util.ViewUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@UnstableApi
public final class MainActivity extends AppCompatActivity implements DownloadPermissionHost {
	private static final String STATE_LAST_URL = "main.last_url";
	private static final Pattern SHARED_URL = Pattern.compile("https?://[\\w./?=&%#-]+", Pattern.CASE_INSENSITIVE);
	private static final long WARM_UP_DELAY_MS = 1_500L;
	private static final float GLASS_BLUR_DP = 24f;
	private final Handler handler = new Handler(Looper.getMainLooper());
	/** Delay after start (and any update notice) before asking about links. */
	private static final long OPEN_LINKS_ASK_DELAY_MS = 2_000L;
	private final Consumer<PlaybackDetails> extrasListener = details -> handler.post(() -> {
		if (this.player != null) this.player.onExtras(details);
	});
	private ActivityGraph graph;
	private TabManager tabManager;
	private TestTubePlayer player;
	/** What Quit runs while this screen exists. */
	@NonNull
	private final Runnable quitApp = this::quitApp;
	/** Quit (or swipe away) handles the cache itself, onDestroy shouldn't again. */
	private boolean quitting;
	private YoutubeExtractor youtubeExtractor;
	private QueueRepository queueRepository;
	private WatchHistory watchHistory;
	@Nullable
	private PlaybackService playbackService;
	@Nullable
	private ServiceConnection serviceConnection;
	@Nullable
	private TextView hintText;
	@NonNull
	private final Runnable hideHintRunnable = this::hideHint;
	private MainActivityViewModel viewModel;
	@Nullable
	private QueueSheet queueSheet;
	@Nullable
	private OnBackPressedCallback appBackCallback;
	private long lastBackTime;
	private boolean bootstrapped;
	private boolean libraryVisible;
	private boolean watchVisible;
	/** Video being dragged to/from the bar, keep the screen below visible. */
	private boolean revealBehind;
	@Nullable
	private View watchContainer;
	@Nullable
	private WatchPanel watchPanel;
	@Nullable
	private View pageContainer;
	@Nullable
	private PageScreen pageScreen;
	private boolean navGuard;
	private int rootNavId = View.NO_ID;
	@Nullable
	private NativeBrowser nativeBrowser;
	@Nullable
	private View nativeContainer;
	private ContentFilters contentFilters;
	@Nullable
	private LoginController loginController;
	@Nullable
	private LibraryScreen libraryScreen;
	@Nullable
	private BottomNavigationView bottomNav;
	@Nullable
	private BottomChrome bottomChrome;
	@Nullable
	private ViewGroup libraryContainer;
	@Nullable
	private ViewGroup shortsContainer;
	@Nullable
	private ShortsScreen shortsScreen;
	@Nullable
	private NativeBrowser.Host shortsHost;
	private boolean shortsVisible;
	/** Between onStart and onStop; only a started activity plays Shorts. */
	private boolean started;
	@Nullable
	private Runnable pendingPermissionAction;
	@Nullable
	private String restoredUrl;
	/** Rebuilding for a new theme; the new one makes its own player. */
	private boolean recreatingForTheme;

	@NonNull
	public ActivityGraph graph() {
		return graph;
	}

	private void onSettingsSaved() {
		if (isFinishing() || isDestroyed()) return;
		player.updateFloatingPlayer();
		player.applyMinimizeMode();
		player.applyPreferredQuality();
		if (watchPanel != null) watchPanel.refreshCommentBox();
		updateTabs();
		// greying and the threshold change how every list looks
		onContentFiltersChanged();
	}

	private void onShortsSettingChanged() {
		if (nativeBrowser != null) nativeBrowser.reloadAll();
		updateTabs();
	}

	private void onContentFiltersChanged() {
		if (nativeBrowser != null) nativeBrowser.onFiltersChanged();
		if (watchPanel != null) watchPanel.onFiltersChanged();
		if (pageScreen != null) pageScreen.onFiltersChanged();
	}

	@Override
	protected void onCreate(@Nullable Bundle savedInstanceState) {
		// chosen theme (NiiX has its own). Before super.onCreate or the damn thing gets built with the
		// manifest's theme first
		setTheme(AppSettings.theme().style);
		EdgeToEdge.enable(this);
		super.onCreate(savedInstanceState);
		setContentView(R.layout.activity_main);
		AppGraph app = AppGraph.of(this);
		graph = new ActivityGraph(this, app);
		tabManager = graph.tabManager;
		player = graph.player;
		QuitReceiver.setCloseScreens(quitApp);
		youtubeExtractor = app.youtubeExtractor();
		// after Home had its go at the network
		handler.postDelayed(app::warmUp, WARM_UP_DELAY_MS);
		queueRepository = app.queueRepository();
		watchHistory = app.watchHistory();
		contentFilters = app.contentFilters();
		restoredUrl = savedInstanceState != null ? savedInstanceState.getString(STATE_LAST_URL) : null;
		viewModel = new ViewModelProvider(this, new ViewModelProvider.Factory() {
			@NonNull
			@Override
			@SuppressWarnings("unchecked")
			public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
				return (T) new MainActivityViewModel(app.queueRepository(), app.playerStateStore(), app.playerPreferences());
			}
		}).get(MainActivityViewModel.class);
		viewModel.getState().observe(this, state -> {
			renderQueueSheet(state);
			if (libraryScreen != null) libraryScreen.renderQueue(state.items(), state.videoId());
		});

		setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);

		View mainView = findViewById(R.id.main);
		ViewCompat.setOnApplyWindowInsetsListener(mainView, (v, insets) -> {
			Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
			Insets tappable = insets.getInsets(WindowInsetsCompat.Type.tappableElement());
			v.setPadding(systemBars.left, systemBars.top, systemBars.right, tappable.bottom);
			return insets;
		});

		hintText = findViewById(R.id.activity_hint_text);
		if (hintText != null) {
			int pad = ViewUtils.dpToPx(this, 16);
			hintText.setPadding(pad, pad / 2, pad, pad / 2);
		}

		bottomNav = findViewById(R.id.bottom_nav);
		// activity already pads for system bars, don't let the nav bar add it again
		if (bottomNav != null) bottomNav.setOnApplyWindowInsetsListener(null);
		libraryContainer = findViewById(R.id.library_container);
		shortsContainer = findViewById(R.id.shorts_container);
		nativeContainer = findViewById(R.id.native_container);
		View browserView = getLayoutInflater().inflate(R.layout.view_native_browser,
						(ViewGroup) nativeContainer, true);
		UpdateManager updates = app.updateManager();
		AiChannelList aiChannels = app.aiChannelList();
		// hide or show AI channels as soon as the list (or a new id) is known
		aiChannels.setOnChanged(this::onContentFiltersChanged);
		aiChannels.start();
		View.OnClickListener aboutClick = v -> SettingsDialog.showSettings(this, updates, aiChannels,
						app.playerPreferences(), contentFilters, this::onShortsSettingChanged, this::onSettingsSaved);
		// theme's logo (NiiX has the pink play); the layout has the standard one
		int logo = AppSettings.theme().logo;
		((ImageView) browserView.findViewById(R.id.browser_logo)).setImageResource(logo);
		((ImageView) browserView.findViewById(R.id.browser_start_logo)).setImageResource(logo);
		browserView.findViewById(R.id.browser_logo).setOnClickListener(aboutClick);
		// search-only Home has no top bar, its big logo opens settings instead
		browserView.findViewById(R.id.browser_start_logo).setOnClickListener(aboutClick);
		browserView.findViewById(R.id.browser_title).setOnClickListener(aboutClick);
		// first start: update check waits for the welcome dialog
		if (AppSettings.welcomeShown()) updates.checkOnStart(this);
		NativeBrowser.Host feedHost = new NativeBrowser.Host() {
			@Override
			public void openVideo(@NonNull FeedItem item) {
				MainActivity.this.openVideo(item.url());
			}

			@Override
			public void openPage(@NonNull String url) {
				tabManager.openTab(url, UrlUtils.getPageClass(url));
			}

			@Override
			public boolean openLink(@NonNull String url) {
				if (UrlUtils.isYoutubeLink(url) || !ExtraLinks.isSupported(url)) return false;
				ExtraLinks.open(MainActivity.this, url, linkTarget);
				return true;
			}

			@Override
			public void showMenu(@NonNull FeedItem item) {
				if (item.videoId() == null) return;
				new MediaItemMenuDialog(MainActivity.this,
								new MediaItemMenuPayload(item.videoId(), item.url(), item.title(), item.author(),
												item.thumbnailUrl(), item.authorUrl()),
								youtubeExtractor, queueRepository, player, contentFilters,
								MainActivity.this::onContentFiltersChanged).show();
			}

			@Override
			public void signIn() {
				LoginController login = loginController;
				if (login == null || login.isShowing()) return;
				login.show(() -> {
					if (nativeBrowser != null) nativeBrowser.reloadAll();
				}, () -> {
					setSubscriptionsAccount(false);
					if (nativeBrowser != null) nativeBrowser.refreshAccountUi();
				});
			}

			@Override
			public boolean accountEnabled() {
				// local follows by default, account feed is opt-in
				return MMKV.defaultMMKV().decodeBool(KEY_SUBS_ACCOUNT, false);
			}

			@Override
			public void logout() {
				if (loginController != null) loginController.signOut();
				setSubscriptionsAccount(false);
				ToastUtils.show(MainActivity.this, R.string.subs_logged_out);
				if (nativeBrowser != null) nativeBrowser.reloadAll();
			}

			@Override
			public void setAccountEnabled(boolean enabled) {
				setSubscriptionsAccount(enabled);
			}

			@Override
			public void enqueue(@NonNull FeedItem item) {
				if (item.videoId() == null) return;
				QueueItem queued = new MediaItemMenuPayload(item.videoId(), item.url(), item.title(), item.author(),
								item.thumbnailUrl(), item.authorUrl()).toQueueItem();
				if (queued.getVideoUrl() == null || queued.getTitle() == null || queued.getTitle().isBlank()) {
					ToastUtils.show(MainActivity.this, R.string.queue_item_unavailable);
					return;
				}
				queueRepository.add(queued);
				player.refreshQueueNav();
				ToastUtils.show(MainActivity.this, R.string.queue_item_added);
			}

			@Override
			public void follow(@NonNull FeedItem item) {
				confirmFollow(item);
			}

			@Override
			public void followChannel(@NonNull FeedItem item) {
				MainActivity.this.followChannel(item);
			}

			@Override
			public void importSubscriptions() {
				importPicker.launch(new String[]{"*/*"});
			}

			@Override
			public void exportSubscriptions() {
				if (LocalSubscriptions.get().all().isEmpty()) {
					ToastUtils.show(MainActivity.this, R.string.subs_export_empty);
					return;
				}
				exportPicker.launch("testtube-subscriptions.csv");
			}

			@Override
			public void onFollowChanged() {
				if (nativeBrowser != null) nativeBrowser.reloadLocalSubscriptions();
				if (watchPanel != null) watchPanel.onFollowChanged();
				if (pageScreen != null) pageScreen.onFollowChanged();
			}
		};
		nativeBrowser = new NativeBrowser(browserView, app.feedClient(), contentFilters, feedHost);
		watchContainer = findViewById(R.id.watch_container);
		View watchView = getLayoutInflater().inflate(R.layout.view_watch, (ViewGroup) watchContainer, true);
		watchPanel = new WatchPanel(watchView, youtubeExtractor, app.feedClient(), tabManager, contentFilters, feedHost);
		pageContainer = findViewById(R.id.page_container);
		View pageView = getLayoutInflater().inflate(R.layout.view_page, (ViewGroup) pageContainer, true);
		pageScreen = new PageScreen(pageView, app.pageSource(), contentFilters, feedHost, visible -> updateContainers());
		setupGlassBars(mainView);
		player.setDetailsListener(details -> {
			if (watchPanel != null) watchPanel.onDetails(details);
		});
		// SoundCloud preview-only song plays from YouTube instead
		player.setWatchReplacer(tabManager::replaceWatch);
		youtubeExtractor.setExtrasListener(extrasListener);
		player.setOnStartedPlaying(() -> {
			if (shortsScreen != null) shortsScreen.pause();
		});
		// long press on the player opens the list menu
		player.setLongPressAction(() -> {
			VideoDetails video = player.currentDetails();
			// the menu is YouTube's (queue, download, share), not for external videos
			if (video == null || ExternalIds.isExternal(video.getId())) return;
			feedHost.showMenu(new FeedItem(FeedItem.Kind.VIDEO, Constant.HOME_URL + "/watch?v=" + video.getId(),
							video.getId(), video.getTitle() == null ? "" : video.getTitle(), video.getAuthor(), video.getUploaderUrl(),
							video.getThumbnailUrl(), -1, -1, null, false));
		});
		setupWatchDrag(mainView);
		tabManager.setHost(new TabManager.Host() {
			@Override
			public void onWatchChanged(@Nullable String url, boolean visible) {
				watchVisible = visible;
				if (watchPanel != null) watchPanel.show(url);
				syncWatchOnScreen();
				updateContainers();
				if (!visible && nativeBrowser != null) nativeBrowser.onFiltersChanged();
			}

			@Override
			public void onNativePage(@NonNull PageSource.Kind kind, @NonNull String url) {
				if (pageScreen != null) pageScreen.open(kind, url);
				updateContainers();
			}

			@Override
			public void onNativeRequested(@NonNull String pageClass) {
				if (pageClass.startsWith("searching:")) {
					String query = pageClass.substring("searching:".length());
					goTo(R.id.nav_home);
					if (nativeBrowser != null && !query.isBlank() && !"null".equals(query)) nativeBrowser.searchFor(query);
					return;
				}
				if (Constant.PAGE_LIBRARY.equals(pageClass) || "history".equals(pageClass)) {
					showLibrary("history".equals(pageClass) ? LibraryScreen.Page.HISTORY : null);
					return;
				}
				boolean subscriptions = Constant.PAGE_SUBSCRIPTIONS.equals(pageClass) && AppSettings.showSubscriptions();
				goTo(subscriptions ? R.id.nav_subscriptions : R.id.nav_home);
			}
		});
		shortsHost = feedHost;
		setupBottomNav();
		updateTabs();
		updateContainers();

		View playerRoot = findViewById(R.id.playerView);
		playerRoot.post(() -> findViewById(R.id.btn_queue).setOnClickListener(v -> showQueueBottomSheet()));
		if (PermissionUtils.needsPostNotificationsPermission()
						&& !PermissionUtils.hasPostNotificationsPermission(this)) {
			ActivityCompat.requestPermissions(
							this,
							PermissionUtils.postNotificationsPermission(),
							PermissionUtils.REQUEST_POST_NOTIFICATIONS);
		}
		serviceConnection = new ServiceConnection() {
			@Override
			public void onServiceConnected(ComponentName name, IBinder binder) {
				playbackService = ((PlaybackService.PlaybackBinder) binder).getService();
				if (player != null && playbackService != null) {
					player.attachPlaybackService(playbackService);
				}
			}

			@Override
			public void onServiceDisconnected(ComponentName name) {
				playbackService = null;
			}
		};
		bindService(new Intent(this, PlaybackService.class), serviceConnection, Context.BIND_AUTO_CREATE);
		appBackCallback = new OnBackPressedCallback(true) {
			@Override
			public void handleOnBackPressed() {
				handleAppBack();
			}
		};
		getOnBackPressedDispatcher().addCallback(this, appBackCallback);

		// sign-in is optional, Subscriptions offers it
		loginController = new LoginController(this);
		mainView.post(this::bootstrap);
	}

	private static final String KEY_SUBS_ACCOUNT = "subs_use_account";
	private static final String KEY_FOLLOW_REMINDERS = "follow_swipe_reminders";
	private static final int FOLLOW_REMINDER_COUNT = 3;

	/** Confirms the first FOLLOW_REMINDER_COUNT swipes. */
	private void confirmFollow(@NonNull FeedItem item) {
		MMKV store = MMKV.defaultMMKV();
		int shown = store.decodeInt(KEY_FOLLOW_REMINDERS, 0);
		String name = item.author() != null && !item.author().isBlank() ? item.author() : getString(R.string.swipe_this_channel);
		if (shown >= FOLLOW_REMINDER_COUNT) {
			followChannel(item);
			return;
		}
		store.encode(KEY_FOLLOW_REMINDERS, shown + 1);
		int left = FOLLOW_REMINDER_COUNT - 1 - shown;
		String indicator = left == 0 ? getString(R.string.swipe_last_reminder)
						: getResources().getQuantityString(R.plurals.swipe_more_reminders, left, left);
		Dialogs.builder(this)
						.setTitle(getString(R.string.swipe_follow_title, name))
						.setMessage(indicator)
						.setPositiveButton(R.string.watch_follow, (d, which) -> followChannel(item))
						.setNegativeButton(R.string.cancel, null)
						.show();
	}

	private void followChannel(@NonNull FeedItem item) {
		String url = item.authorUrl();
		String id = LocalSubscriptions.channelIdOf(url);
		String name = item.author() != null ? item.author() : "";
		if (id != null) {
			if (LocalSubscriptions.get().add(new LocalSubscriptions.Channel(id, name))) {
				ToastUtils.show(this, R.string.subs_followed);
				onFollowedChannelsChanged();
			} else {
				ToastUtils.show(this, R.string.swipe_already_following);
			}
			return;
		}
		if (url == null || url.isBlank()) {
			ToastUtils.show(this, R.string.subs_add_failed);
			return;
		}
		AppGraph.of(this).feedClient().resolveChannel(url).whenComplete((channel, error) -> runOnUiThread(() -> {
			if (error != null || channel == null) {
				ToastUtils.show(this, R.string.subs_add_failed);
				return;
			}
			LocalSubscriptions.get().add(channel);
			ToastUtils.show(this, R.string.subs_followed);
			onFollowedChannelsChanged();
		}));
	}

	private void onFollowedChannelsChanged() {
		if (nativeBrowser != null) nativeBrowser.reloadLocalSubscriptions();
		if (watchPanel != null) watchPanel.onFollowChanged();
		if (pageScreen != null) pageScreen.onFollowChanged();
	}

	private static final int MAX_IMPORT_BYTES = 5_000_000;

	private final ActivityResultLauncher<String> exportPicker =
					registerForActivityResult(new ActivityResultContracts.CreateDocument("text/csv"), uri -> {
						if (uri == null) return;
						writePicked(uri, LocalSubscriptions.get().exportCsv(), saved ->
										ToastUtils.show(this, saved ? R.string.subs_export_done : R.string.subs_export_failed));
					});

	/** Reads a channel list (Takeout csv, NewPipe, OPML, plain links) and follows them. */
	private final ActivityResultLauncher<String[]> importPicker =
					registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
						if (uri == null) return;
						readPicked(uri, text -> {
							int count = text == null ? -1 : LocalSubscriptions.get().addAll(LocalSubscriptions.parseImport(text));
							if (count < 0) {
								ToastUtils.show(this, R.string.subs_import_failed);
								return;
							}
							ToastUtils.show(this, getResources().getQuantityString(R.plurals.subs_import_done, count, count));
							onFollowedChannelsChanged();
						});
					});

	private final ActivityResultLauncher<String> playlistExportPicker =
					registerForActivityResult(new ActivityResultContracts.CreateDocument("application/json"), uri -> {
						if (uri == null) return;
						writePicked(uri, LocalPlaylists.of(this).exportJson(), saved ->
										ToastUtils.show(this, saved ? R.string.playlist_export_done : R.string.playlist_export_failed));
					});

	private final ActivityResultLauncher<String[]> playlistImportPicker =
					registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
						if (uri == null) return;
						readPicked(uri, text -> {
							int count = text == null ? -1 : LocalPlaylists.of(this).importJson(text);
							ToastUtils.show(this, count < 0 ? getString(R.string.playlist_import_failed)
											: getResources().getQuantityString(R.plurals.playlist_import_done, count, count));
						});
					});

	/** Reads a picked file off the main thread (it may sit on something slow like Drive); null if it can't. */
	private void readPicked(@NonNull Uri uri, @NonNull Consumer<String> done) {
		AppGraph.of(this).executor().execute(() -> {
			String text = null;
			try (InputStream stream = getContentResolver().openInputStream(uri)) {
				if (stream != null) {
					ByteArrayOutputStream buffer = new ByteArrayOutputStream();
					byte[] chunk = new byte[8192];
					int read;
					while ((read = stream.read(chunk)) != -1 && buffer.size() < MAX_IMPORT_BYTES) {
						buffer.write(chunk, 0, read);
					}
					text = buffer.toString(StandardCharsets.UTF_8.name());
				}
			} catch (IOException | RuntimeException e) {
				Log.w("MainActivity", "import failed", e);
			}
			String result = text;
			runOnUiThread(() -> {
				if (!isDestroyed()) done.accept(result);
			});
		});
	}

	/** Writes a picked file off the main thread; {@code done} gets whether it worked. */
	private void writePicked(@NonNull Uri uri, @NonNull String text, @NonNull Consumer<Boolean> done) {
		AppGraph.of(this).executor().execute(() -> {
			boolean saved = false;
			try (OutputStream stream = getContentResolver().openOutputStream(uri)) {
				if (stream != null) {
					stream.write(text.getBytes(StandardCharsets.UTF_8));
					saved = true;
				}
			} catch (IOException | RuntimeException e) {
				Log.w("MainActivity", "export failed", e);
			}
			boolean result = saved;
			runOnUiThread(() -> {
				if (!isDestroyed()) done.accept(result);
			});
		});
	}

	private void setSubscriptionsAccount(boolean enabled) {
		MMKV.defaultMMKV().encode(KEY_SUBS_ACCOUNT, enabled);
	}

	private void bootstrap() {
		if (bootstrapped) return;
		bootstrapped = true;
		goTo(R.id.nav_home);
		String crash = AppSettings.welcomeShown() ? CrashLog.take(this) : null;
		if (crash != null) ErrorDialog.show(this, getString(R.string.crash_last_time), crash);
		if (!AppSettings.welcomeShown()) {
			AppGraph app = AppGraph.of(this);
			UpdateManager updates = app.updateManager();
			SettingsDialog.showWelcome(this, updates, app.aiChannelList(), app.playerPreferences(),
							app.contentFilters(), this::onShortsSettingChanged, () -> {
								AppSettings.setWelcomeShown();
								onSettingsSaved();
								if (!isFinishing() && !isDestroyed()) updates.checkOnStart(this);
								askOpenLinksSoon();
							});
		} else {
			askOpenLinksSoon();
		}
		String initialUrl = restoredUrl;
		if (initialUrl != null && !initialUrl.isBlank()) {
			tabManager.openTab(initialUrl, UrlUtils.getPageClass(initialUrl));
		}
		handleIntent(getIntent());
	}

	private void setupBottomNav() {
		if (bottomNav == null) return;
		bottomNav.setOnItemSelectedListener(item -> {
			if (!navGuard) showRoot(item.getItemId());
			return true;
		});
		bottomNav.setOnItemReselectedListener(item -> {
			int id = item.getItemId();
			if (id == R.id.nav_shorts) {
				if (!shortsVisible || watchVisible || (pageScreen != null && pageScreen.isVisible())) showRoot(id);
				return;
			}
			boolean onScreen = !watchVisible && (pageScreen == null || !pageScreen.isVisible())
							&& (id == R.id.nav_library) == libraryVisible
							&& (id == R.id.nav_library || nativeBrowser == null
							|| nativeBrowser.mode() != NativeBrowser.Mode.SEARCH);
			if (onScreen && id != R.id.nav_library && nativeBrowser != null) {
				nativeBrowser.reselect();
			} else if (!onScreen) {
				showRoot(id);
			}
		});
	}

	/** Selects a bottom tab and shows its screen. */
	private void goTo(int navId) {
		if (bottomNav != null && bottomNav.getSelectedItemId() != navId) {
			navGuard = true;
			bottomNav.setSelectedItemId(navId);
			navGuard = false;
		}
		showRoot(navId);
	}

	private void showRoot(int navId) {
		boolean changed = navId != rootNavId;
		rootNavId = navId;
		libraryVisible = navId == R.id.nav_library;
		shortsVisible = navId == R.id.nav_shorts;
		tabManager.showNative();
		if (pageScreen != null) pageScreen.clear();
		if (libraryVisible) {
			buildLibrary();
		} else if (shortsVisible) {
			buildShorts();
		} else if (nativeBrowser != null) {
			nativeBrowser.show(navId == R.id.nav_subscriptions
							? NativeBrowser.Mode.SUBSCRIPTIONS : NativeBrowser.Mode.HOME);
		}
		if (libraryScreen != null) libraryScreen.setVisible(libraryVisible && started);
		updateContainers();
		// short fade on tab change so screens don't pop in
		View shown = libraryVisible ? libraryContainer : shortsVisible ? shortsContainer : nativeContainer;
		if (changed && shown != null && shown.getVisibility() == View.VISIBLE) ViewUtils.fadeIn(shown);
	}

	private void showLibrary(@Nullable LibraryScreen.Page page) {
		goTo(R.id.nav_library);
		if (page != null && libraryScreen != null) libraryScreen.select(page);
	}

	private void buildShorts() {
		if (shortsScreen != null || shortsContainer == null || shortsHost == null) return;
		View view = getLayoutInflater().inflate(R.layout.view_shorts, shortsContainer, true);
		AppGraph app = AppGraph.of(this);
		ShortsEngine engine = new ShortsEngine(this, app.simpleCache(), app.playerPreferences()::getPreferredQuality);
		shortsScreen = new ShortsScreen(view, app.feedClient(), youtubeExtractor, engine, contentFilters,
						app.watchHistory(), app.executor(), shortsHost);
		// a Short and a normal video never play at once
		shortsScreen.setOnStartedPlaying(() -> {
			if (player != null && player.isPlaying()) player.pause();
		});
	}

	/** Shows the Shorts and Subscriptions tabs per settings; an open hidden tab goes Home. */
	private void updateTabs() {
		if (bottomNav == null) return;
		boolean shorts = AppSettings.showShorts();
		boolean subscriptions = AppSettings.showSubscriptions();
		MenuItem shortsItem = bottomNav.getMenu().findItem(R.id.nav_shorts);
		if (shortsItem != null) shortsItem.setVisible(shorts);
		MenuItem subscriptionsItem = bottomNav.getMenu().findItem(R.id.nav_subscriptions);
		if (subscriptionsItem != null) subscriptionsItem.setVisible(subscriptions);
		int selected = bottomNav.getSelectedItemId();
		if ((!shorts && selected == R.id.nav_shorts) || (!subscriptions && selected == R.id.nav_subscriptions)) {
			goTo(R.id.nav_home);
		}
	}

	private void buildLibrary() {
		if (libraryScreen != null || libraryContainer == null) return;
		View view = getLayoutInflater().inflate(R.layout.view_library, libraryContainer, true);
		libraryScreen = new LibraryScreen(this, view, watchHistory, new LibraryScreen.Host() {
			@Override
			public void openVideo(@NonNull String url) {
				MainActivity.this.openVideo(url);
			}

			@Override
			public void playPlaylist(@NonNull String url, boolean shuffle) {
				// Shuffle plays the playlist shuffled until changed, Play all in order
				if (player != null) {
					PlayerLoopMode mode = player.getLoopMode();
					if (shuffle && mode != PlayerLoopMode.PLAYLIST_RANDOM) player.setLoopMode(PlayerLoopMode.PLAYLIST_RANDOM);
					else if (!shuffle && mode == PlayerLoopMode.PLAYLIST_RANDOM) player.setLoopMode(PlayerLoopMode.PLAYLIST_NEXT);
				}
				MainActivity.this.openVideo(url);
			}

			@Override
			public boolean isWatched(@NonNull String videoId) {
				return contentFilters.isWatched(videoId);
			}

			@Override
			public void importPlaylists() {
				playlistImportPicker.launch(new String[]{"*/*"});
			}

			@Override
			public void exportPlaylists() {
				playlistExportPicker.launch("testtube-playlists.json");
			}

			@Override
			public void removeQueueItem(@NonNull String videoId) {
				viewModel.removeQueueItem(videoId);
			}

			@Override
			public void moveQueue(@NonNull List<QueueItem> order) {
				viewModel.moveQueue(order);
			}

			@Override
			public void clearQueue() {
				viewModel.clearQueue();
			}
		});
		if (bottomChrome != null) {
			bottomChrome.addAll(view, R.id.panel_queue_list, R.id.panel_queue_empty, R.id.history_list,
							R.id.history_empty, R.id.download_list, R.id.download_empty, R.id.playlists_list,
							R.id.playlist_items, R.id.playlist_empty);
		}
		MainActivityViewModel.UiState state = uiState();
		libraryScreen.renderQueue(state.items(), state.videoId());
	}

	/**
	 * Mini player and bottom bar float over Home, Subscriptions, Library and channel pages (frosted
	 * in NiiX, solid otherwise) and the lists scroll on under them.
	 */
	private void setupGlassBars(@NonNull View root) {
		View miniBar = findViewById(R.id.mini_bar);
		if (miniBar == null || bottomNav == null) return;
		BlurTarget[] targets = blurTargets();
		float blurPx = GLASS_BLUR_DP * getResources().getDisplayMetrics().density;
		int glass = ViewUtils.themeColor(this, R.attr.ttGlassBar);
		int solid = ViewUtils.themeColor(this, R.attr.ttGlassBarSolid);
		int base = ViewUtils.themeColor(this, com.google.android.material.R.attr.colorSurface);
		int hairline = ViewUtils.themeColor(this, R.attr.ttGlassHairline);
		GlassBackground.install(miniBar, glass, solid, base, hairline, blurPx, targets);
		GlassBackground.install(bottomNav, glass, solid, base, hairline, blurPx, targets);
		// a translucent bar shows its own shadow through itself and that looks like crap
		miniBar.setElevation(0f);
		bottomNav.setElevation(0f);
		bottomChrome = new BottomChrome(root, miniBar, bottomNav);
		bottomChrome.addAll(nativeContainer, R.id.browser_list, R.id.browser_message, R.id.browser_start);
		bottomChrome.addAll(pageContainer, R.id.page_list, R.id.page_message);
	}

	@NonNull
	private BlurTarget[] blurTargets() {
		List<BlurTarget> targets = new ArrayList<>(3);
		for (View container : new View[]{nativeContainer, libraryContainer, pageContainer}) {
			if (container instanceof BlurTarget target) targets.add(target);
		}
		return targets.toArray(new BlurTarget[0]);
	}

	private void setupWatchDrag(@NonNull View root) {
		View playerView = findViewById(R.id.playerView);
		View miniBar = findViewById(R.id.mini_bar);
		if (playerView == null || miniBar == null || bottomNav == null || watchContainer == null) return;
		WatchDragger.Host host = new WatchDragger.Host() {
			@Override
			public boolean canMinimize() {
				return tabManager.canMinimizeWatch();
			}

			@Override
			public void minimize() {
				tabManager.minimizeWatch();
			}

			@Override
			public void restore() {
				player.restoreFromMiniPlayer();
			}

			@Override
			public void setRevealed(boolean revealed) {
				revealBehind = revealed;
				updateContainers();
			}

			@Nullable
			@Override
			public RectF floatingTarget() {
				return player.floatingTarget();
			}
		};
		player.setWatchDrag(new WatchDragger(root, playerView, watchContainer, miniBar, bottomNav, host));
	}

	private void updateContainers() {
		boolean watchCovers = watchVisible && !revealBehind;
		boolean pageVisible = pageScreen != null && pageScreen.isVisible() && !watchCovers;
		boolean covered = watchCovers || pageVisible;
		if (watchContainer != null) watchContainer.setVisibility(watchVisible ? View.VISIBLE : View.GONE);
		if (pageContainer != null) pageContainer.setVisibility(pageVisible ? View.VISIBLE : View.GONE);
		if (nativeContainer != null) {
			nativeContainer.setVisibility(!covered && !libraryVisible && !shortsVisible ? View.VISIBLE : View.GONE);
		}
		if (libraryContainer != null) {
			libraryContainer.setVisibility(!covered && libraryVisible ? View.VISIBLE : View.GONE);
		}
		boolean shortsOnScreen = !covered && shortsVisible;
		if (shortsContainer != null) shortsContainer.setVisibility(shortsOnScreen ? View.VISIBLE : View.GONE);
		if (shortsScreen != null) shortsScreen.setActive(shortsOnScreen && started && !revealBehind);
	}

	private void openVideo(@NonNull String url) {
		tabManager.openTab(url, Constant.PAGE_WATCH);
	}

	@Override
	protected void onNewIntent(@NonNull Intent intent) {
		super.onNewIntent(intent);
		setIntent(intent);
		handleIntent(intent);
	}

	@Override
	public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, @NonNull Configuration newConfig) {
		super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
		// closing the floating window (not expanding) leaves the activity stopped
		boolean closed = !isInPictureInPictureMode && getLifecycle().getCurrentState() == Lifecycle.State.CREATED;
		player.onPictureInPictureModeChanged(isInPictureInPictureMode, closed);
		if (closed) player.pause();
		syncWatchOnScreen();
	}

	/** Live chat only runs while the watch screen can actually be seen. */
	private void syncWatchOnScreen() {
		if (watchPanel != null) {
			watchPanel.setOnScreen(watchVisible && started && !DeviceUtils.isInPictureInPictureMode(this));
		}
	}

	/** Home or recents while playing: floating player, if enabled. */
	@Override
	protected void onUserLeaveHint() {
		super.onUserLeaveHint();
		if (player != null) player.onUserLeaveHint();
	}

	private void handleIntent(@Nullable Intent intent) {
		if (intent == null || !bootstrapped) return;
		String action = intent.getAction();
		boolean isDownloadAction = "TRIGGER_DOWNLOAD_FROM_SHARE".equals(action);

		if (DownloadService.ACTION_OPEN_DOWNLOADS.equals(action)) {
			showLibrary(LibraryScreen.Page.DOWNLOADS);
			return;
		}

		String url = null;
		if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
			url = intent.getData().toString();
		} else if (Intent.ACTION_SEND.equals(action) || isDownloadAction) {
			// pull a YouTube URL out of shared text
			String text = intent.getStringExtra(Intent.EXTRA_TEXT);
			if (text != null) {
				Matcher m = SHARED_URL.matcher(text);
				url = m.find() ? m.group() : null;
			}
		}

		if (url != null && url.regionMatches(true, 0, "http://", 0, 7)) {
			url = "https://" + url.substring(7);
		}
		// TestTube+ also opens Spotify, Facebook and SoundCloud links
		if (url != null && !isDownloadAction && !UrlUtils.isYoutubeLink(url) && ExtraLinks.isSupported(url)) {
			ExtraLinks.open(this, url, linkTarget);
			return;
		}
		// otherwise only YouTube links. A link Android sent that isn't one (Facebook's start page, say)
		// goes on to another app instead of nowhere.
		if (url != null && !UrlUtils.isYoutubeLink(url)) {
			if (Intent.ACTION_VIEW.equals(action)) openElsewhere(url);
			url = null;
		}
		if (url != null) {
			if (isDownloadAction) {
				String loadUrl = url.replace(Constant.YOUTUBE_MOBILE_HOST, "www.youtube.com");
				long fetchToast = ToastUtils.show(this, R.string.fetching_download_links);
				handler.postDelayed(() -> ToastUtils.cancel(fetchToast), 1000);
				handler.postDelayed(() -> new DownloadDialog(loadUrl, this, youtubeExtractor).show(), 600);
			} else {
				String loadUrl = url.replace("www.youtube.com", Constant.YOUTUBE_MOBILE_HOST);
				tabManager.openTab(loadUrl, UrlUtils.getPageClass(loadUrl));
			}
		}
	}

	/**
	 * Once the first screen settled: offer to let links open here (12+ asks the user) if some don't
	 * and they weren't asked about.
	 */
	private void askOpenLinksSoon() {
		handler.postDelayed(() -> {
			if (!isFinishing() && !isDestroyed()) LinkDefaults.maybeAsk(this);
		}, OPEN_LINKS_ASK_DELAY_MS);
	}

	/** Lets another app (usually the browser) open a link we don't play. */
	private void openElsewhere(@NonNull String url) {
		Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
		Intent chooser = Intent.createChooser(view, null)
						.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,
										new ComponentName[]{new ComponentName(this, MainActivity.class)});
		try {
			startActivity(chooser);
		} catch (ActivityNotFoundException ignored) {
			// nothing else opens it
		}
	}

	/** Where a Spotify link's YouTube matches go. */
	private final LinkTarget linkTarget = new LinkTarget() {
		@Override
		public void playVideo(@NonNull String videoId) {
			String loadUrl = "https://" + Constant.YOUTUBE_MOBILE_HOST + "/watch?v=" + videoId;
			tabManager.openTab(loadUrl, UrlUtils.getPageClass(loadUrl));
		}

		@Override
		public void queueVideo(@NonNull String videoId, @NonNull String title, @Nullable String author,
		                       @Nullable String thumbnailUrl) {
			if (queueRepository == null) return;
			queueRepository.add(new QueueItem(videoId, "https://www.youtube.com/watch?v=" + videoId, title, author,
							thumbnailUrl));
			if (player != null) player.refreshQueueNav();
		}

		@Override
		public void playUrl(@NonNull String url) {
			tabManager.openWatch(url);
		}

		@Override
		public void queueUrl(@NonNull String id, @NonNull String url, @NonNull String title, @Nullable String author,
		                     @Nullable String thumbnailUrl) {
			if (queueRepository == null) return;
			queueRepository.add(new QueueItem(id, url, title, author, thumbnailUrl));
			if (player != null) player.refreshQueueNav();
		}

		@Override
		public void search(@NonNull String query) {
			goTo(R.id.nav_home);
			if (nativeBrowser != null && !query.isBlank()) nativeBrowser.searchFor(query);
		}

		@Override
		public boolean isAlive() {
			return !isFinishing() && !isDestroyed();
		}
	};

	private void showQueueBottomSheet() {
		if (DeviceUtils.isInPictureInPictureMode(this)) return;
		BottomSheetDialog dialog = new BottomSheetDialog(this);
		View sheetView = getLayoutInflater().inflate(R.layout.bottom_sheet_queue, new FrameLayout(this), false);
		dialog.setContentView(sheetView);

		ImageButton closeButton = sheetView.findViewById(R.id.btn_queue_close);
		ImageButton downloadButton = sheetView.findViewById(R.id.btn_queue_download);
		ImageButton orderButton = sheetView.findViewById(R.id.btn_queue_order);
		ImageButton clearButton = sheetView.findViewById(R.id.btn_queue_clear);
		TextView emptyView = sheetView.findViewById(R.id.queue_empty);
		RecyclerView recyclerView = sheetView.findViewById(R.id.queue_items_recycler);
		QueueAdapter adapter = new QueueAdapter(new QueueAdapter.Actions() {
			@Override
			public void onPlayRequested(@NonNull QueueItem item) {
				dialog.dismiss();
				if (item.getVideoUrl() != null) {
					tabManager.playInWatch(item.getVideoUrl());
				}
			}

			@Override
			public void onDeleteRequested(@NonNull QueueItem item) {
				Dialogs.builder(MainActivity.this)
								.setMessage(R.string.remove_queue_item_confirmation)
								.setPositiveButton(R.string.confirm, (d, which) -> {
									String videoId = item.getVideoId();
									if (videoId == null) return;
									viewModel.removeQueueItem(videoId);
								})
								.setNegativeButton(R.string.cancel, null)
								.show();
			}
		});
		QueueSheet sheet = new QueueSheet(orderButton, emptyView, recyclerView, adapter);
		queueSheet = sheet;
		recyclerView.setLayoutManager(new LinearLayoutManager(this));
		recyclerView.setAdapter(adapter);
		recyclerView.setNestedScrollingEnabled(true);
		recyclerView.setOverScrollMode(View.OVER_SCROLL_NEVER);
		new ItemTouchHelper(new QueueTouch(adapter::moveItem, new QueueTouch.DragStateCallback() {
			@Override
			public void onDragStateChanged(boolean dragging) {
				if (sheet.behavior != null) sheet.behavior.setDraggable(!dragging);
			}

			@Override
			public void onDragFinished() {
				viewModel.moveQueue(adapter.snapshotItems());
				if (sheet.behavior != null) sheet.behavior.setDraggable(true);
			}
		})).attachToRecyclerView(recyclerView);

		closeButton.setOnClickListener(v -> dialog.dismiss());
		downloadButton.setOnClickListener(v -> {
			dialog.dismiss();
			List<QueueItem> items = uiState().items();
			if (items.isEmpty()) {
				ToastUtils.show(this, R.string.queue_download_unavailable);
				return;
			}
			List<PlaylistDownloadItem> dialogItems = new ArrayList<>();
			for (int i = 0; i < items.size(); i++) {
				QueueItem queueItem = items.get(i);
				// the downloader is YouTube only, external items stay out
				if (ExternalIds.isExternal(queueItem.getVideoId()) || ExternalIds.isExternalUrl(queueItem.getVideoUrl())) {
					continue;
				}
				String videoId = queueItem.getVideoId() != null
								? queueItem.getVideoId()
								: YoutubeExtractor.getVideoId(queueItem.getVideoUrl());
				String itemUrl = queueItem.getVideoUrl() != null && !queueItem.getVideoUrl().isBlank()
								? queueItem.getVideoUrl()
								: videoId == null || videoId.isBlank()
								? null
								: "https://www.youtube.com/watch?v=" + videoId;
				PlaylistDownloadItem item = new PlaylistDownloadItem(
								dialogItems.size(),
								videoId == null ? "unknown" : videoId,
								itemUrl == null ? "" : itemUrl);
				item.setTitle(queueItem.getTitle());
				item.setAuthor(queueItem.getAuthor());
				item.setThumbnailUrl(queueItem.getThumbnailUrl());
				if (videoId == null || itemUrl == null || itemUrl.isBlank()) {
					item.setAvailabilityStatus(PlaylistDownloadItem.AvailabilityStatus.LOAD_FAILED);
					item.setFailureReason(getString(R.string.playlist_download_status_failed));
					item.setSelected(false);
				} else {
					item.setAvailabilityStatus(PlaylistDownloadItem.AvailabilityStatus.READY);
					item.setSelected(true);
				}
				dialogItems.add(item);
			}
			if (dialogItems.isEmpty()) {
				ToastUtils.show(this, R.string.queue_download_unavailable);
				return;
			}
			new PlaylistDownloadDialog(
							getString(R.string.queue),
							dialogItems,
							this,
							youtubeExtractor).show();
		});
		orderButton.setOnClickListener(v -> {
			PlayerLoopMode newMode = uiState().loopMode().next();
			player.setLoopMode(newMode);
		});
		clearButton.setOnClickListener(v -> Dialogs.builder(this)
						.setMessage(R.string.clear_queue_confirmation)
						.setPositiveButton(R.string.confirm, (d, which) -> viewModel.clearQueue())
						.setNegativeButton(R.string.cancel, null)
						.show());
		dialog.setOnShowListener(ignored -> {
			final FrameLayout bottomSheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
			if (bottomSheet == null) return;
			BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(bottomSheet);
			sheet.behavior = behavior;
			int sheetBasePaddingBottom = sheetView.getPaddingBottom();
			int recyclerBasePaddingBottom = recyclerView.getPaddingBottom();
			int recyclerTrailingSpace = Math.round(getResources().getDisplayMetrics().density * 24);
			View mainView = findViewById(R.id.main);
			WindowInsetsCompat rootInsets = mainView != null
							? ViewCompat.getRootWindowInsets(mainView)
							: ViewCompat.getRootWindowInsets(bottomSheet);
			int bottomInset = rootInsets != null
							? rootInsets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
							: 0;
			sheetView.setPadding(
							sheetView.getPaddingLeft(),
							sheetView.getPaddingTop(),
							sheetView.getPaddingRight(),
							sheetBasePaddingBottom + Math.max(0, bottomInset));
			// keep the last row visible
			recyclerView.setPadding(
							recyclerView.getPaddingLeft(),
							recyclerView.getPaddingTop(),
							recyclerView.getPaddingRight(),
							recyclerBasePaddingBottom + Math.max(Math.max(0, bottomInset), Math.max(0, recyclerTrailingSpace)));
			View playerRoot = findViewById(R.id.playerView);
			int mainHeight = mainView != null ? mainView.getHeight() : 0;
			int topInset = mainView != null ? mainView.getPaddingTop() : 0;
			int playerBottom = playerRoot != null ? playerRoot.getBottom() : 0;
			final int maxSheetHeight;
			if (mainHeight <= 0) {
				maxSheetHeight = 0;
			} else if (uiState().miniPlayer()) {
				maxSheetHeight = Math.max(0, mainHeight - Math.max(0, topInset));
			} else if (playerBottom <= 0 || playerBottom >= mainHeight) {
				maxSheetHeight = mainHeight;
			} else {
				maxSheetHeight = mainHeight - playerBottom;
			}
			final ViewGroup.LayoutParams bottomSheetLayoutParams = bottomSheet.getLayoutParams();
			if (bottomSheetLayoutParams != null && maxSheetHeight > 0) {
				bottomSheetLayoutParams.height = maxSheetHeight;
				bottomSheet.setLayoutParams(bottomSheetLayoutParams);
			}
			final ViewGroup.LayoutParams sheetLayoutParams = sheetView.getLayoutParams();
			if (sheetLayoutParams != null && maxSheetHeight > 0) {
				sheetLayoutParams.height = maxSheetHeight;
				sheetView.setLayoutParams(sheetLayoutParams);
			}
			behavior.setPeekHeight(maxSheetHeight > 0 ? maxSheetHeight : sheetView.getMeasuredHeight());
			behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
			sheet.scrollPending = true;
			renderQueueSheet(uiState());
		});
		dialog.setOnDismissListener(d -> {
			if (queueSheet == sheet) {
				queueSheet = null;
			}
		});
		renderQueueSheet(uiState());
		dialog.show();
	}

	@NonNull
	private MainActivityViewModel.UiState uiState() {
		final MainActivityViewModel.UiState state = viewModel.getState().getValue();
		if (state != null) return state;
		return new MainActivityViewModel.UiState(
						queueRepository.getItems(),
						player.getVideoId(),
						player.getLoopMode(),
						player.isInMiniPlayer());
	}

	private void renderQueueSheet(@NonNull MainActivityViewModel.UiState state) {
		QueueSheet sheet = queueSheet;
		if (sheet == null) return;
		renderLoop(sheet.orderButton, state.loopMode());
		sheet.adapter.replaceItems(state.items(), state.videoId());
		boolean empty = state.items().isEmpty();
		sheet.emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
		sheet.recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
		if (sheet.scrollPending) {
			scrollQueueToPlaying(sheet.recyclerView, state.items(), state.videoId());
			sheet.scrollPending = false;
		}
	}

	private void scrollQueueToPlaying(@NonNull RecyclerView recyclerView,
	                                  @NonNull List<QueueItem> items,
	                                  @Nullable String playingId) {
		if (playingId == null) return;
		int playingPosition = -1;
		for (int i = 0; i < items.size(); i++) {
			if (playingId.equals(items.get(i).getVideoId())) {
				playingPosition = i;
				break;
			}
		}
		if (playingPosition < 0) return;
		int target = playingPosition;
		recyclerView.post(() -> {
			final RecyclerView.LayoutManager layoutManager = recyclerView.getLayoutManager();
			if (layoutManager instanceof LinearLayoutManager linearLayoutManager) {
				linearLayoutManager.scrollToPositionWithOffset(
								target,
								Math.max(0, recyclerView.getPaddingTop()) + Math.max(0, recyclerView.getHeight()) / 3);
				return;
			}
			recyclerView.scrollToPosition(target);
		});
	}

	private void renderLoop(@NonNull ImageButton button, @NonNull PlayerLoopMode mode) {
		switch (mode) {
			case PLAYLIST_NEXT -> {
				button.setImageResource(R.drawable.ic_playback_end_next);
				button.setContentDescription(getString(R.string.playback_end_next));
			}
			case LOOP_ONE -> {
				button.setImageResource(R.drawable.ic_playback_end_loop);
				button.setContentDescription(getString(R.string.playback_end_loop));
			}
			case PAUSE_AT_END -> {
				button.setImageResource(R.drawable.ic_playback_end_pause);
				button.setContentDescription(getString(R.string.playback_end_pause));
			}
			case PLAYLIST_RANDOM -> {
				button.setImageResource(R.drawable.ic_playback_end_shuffle);
				button.setContentDescription(getString(R.string.playback_end_playlist_random));
			}
		}
	}

	public void handleAppBack() {
		if (loginController != null && loginController.isShowing()) {
			loginController.handleBack();
			return;
		}
		if (DeviceUtils.isInPictureInPictureMode(this)) {
			if (appBackCallback != null) {
				appBackCallback.setEnabled(false);
			}
			getOnBackPressedDispatcher().onBackPressed();
			if (appBackCallback != null) {
				appBackCallback.setEnabled(true);
			}
			return;
		}
		if (player != null && player.isFullscreen()) {
			player.exitFullscreen();
			return;
		}
		if (watchVisible) {
			tabManager.goBack();
			return;
		}
		if (pageScreen != null && pageScreen.back()) {
			updateContainers();
			return;
		}
		if (libraryVisible && libraryScreen != null && libraryScreen.back()) return;
		if (libraryVisible || shortsVisible) {
			goTo(R.id.nav_home);
			return;
		}
		if (nativeBrowser != null) {
			if (nativeBrowser.handleBack()) return;
			if (nativeBrowser.mode() == NativeBrowser.Mode.SUBSCRIPTIONS) {
				goTo(R.id.nav_home);
				return;
			}
		}
		long time = System.currentTimeMillis();
		if (time - lastBackTime < 2_000L) {
			finish();
		} else {
			lastBackTime = time;
			ToastUtils.show(this, R.string.press_back_again_to_exit);
		}
	}

	public void showHint(@NonNull String text, long durationMs) {
		if (hintText == null || DeviceUtils.isInPictureInPictureMode(this)) return;
		hintText.setText(text);
		hintText.setVisibility(View.VISIBLE);
		hintText.bringToFront();
		hintText.setTranslationZ(1000f);
		hintText.setAlpha(1.0f);
		ViewUtils.animateViewAlpha(hintText, 1.0f, View.GONE);
		handler.removeCallbacks(hideHintRunnable);
		if (durationMs > 0) {
			handler.postDelayed(hideHintRunnable, durationMs);
		}
	}

	public void hideHint() {
		if (hintText != null) {
			ViewUtils.animateViewAlpha(hintText, 0.0f, View.GONE);
		}
	}

	@Override
	protected void onStart() {
		super.onStart();
		started = true;
		syncWatchOnScreen();
		if (player != null) player.setVideoEnabled(true);
		if (libraryScreen != null) libraryScreen.setVisible(libraryVisible);
		updateContainers();
	}

	/** Audio only in the background, saves data. */
	@Override
	protected void onStop() {
		super.onStop();
		started = false;
		syncWatchOnScreen();
		if (shortsScreen != null) shortsScreen.setActive(false);
		if (libraryScreen != null) libraryScreen.setVisible(false);
		if (player != null && !isChangingConfigurations() && !DeviceUtils.isInPictureInPictureMode(this)) {
			player.setVideoEnabled(false);
		}
	}

	@Override
	protected void onResume() {
		super.onResume();
		if (player != null && player.isInMiniPlayer() && !DeviceUtils.isInPictureInPictureMode(this)) {
			player.restoreInAppMiniPlayerUiIfNeeded();
		}
	}

	@Override
	protected void onDestroy() {
		super.onDestroy();
		QuitReceiver.clearCloseScreens(quitApp);
		if (youtubeExtractor != null) youtubeExtractor.removeExtrasListener(extrasListener);
		if (nativeBrowser != null) nativeBrowser.release();
		if (watchPanel != null) watchPanel.release();
		if (shortsScreen != null) shortsScreen.release();
		if (libraryScreen != null) libraryScreen.release();
		if (bottomChrome != null) bottomChrome.release();
		if (serviceConnection != null) unbindService(serviceConnection);
		if ((!isChangingConfigurations() || recreatingForTheme) && player != null) player.release();
		// closed for good (not rebuilt), the player let go of the cache by now
		if (isFinishing() && !isChangingConfigurations() && !quitting && AppSettings.clearCacheOnExit()) {
			AppGraph.of(this).clearCachesOnExit(null);
		}
	}

	@Override
	public void onRequestPermissionsResult(int requestCode,
	                                       @NonNull String[] permissions,
	                                       @NonNull int[] grantResults) {
		super.onRequestPermissionsResult(requestCode, permissions, grantResults);
		if (requestCode != PermissionUtils.REQUEST_STORAGE_PERMISSION) return;
		Runnable action = pendingPermissionAction;
		pendingPermissionAction = null;
		if (action != null && PermissionUtils.allGranted(grantResults)) action.run();
	}

	/**
	 * Quit or swipe from recents: sound stops now, notification goes, every screen closes.
	 * onDestroy releases the player; {@link QuitReceiver} handles the cache.
	 */
	private void quitApp() {
		quitting = true;
		if (player != null) player.pause();
		if (playbackService != null) playbackService.hideNotification();
		finishAndRemoveTask();
	}

	/** Rebuilds the screen in the new colours. The open video stops and reopens. */
	void recreateForTheme() {
		recreatingForTheme = true;
		recreate();
	}

	@Override
	protected void onSaveInstanceState(@NonNull Bundle outState) {
		super.onSaveInstanceState(outState);
		// rebuilt for a theme: the video comes back even if it was minimized
		String url = watchVisible || recreatingForTheme ? tabManager.getWatchUrl() : null;
		if (url != null) {
			outState.putString(STATE_LAST_URL, url);
		}
	}

	@Override
	public void requestDownloadStoragePermission(@NonNull Runnable onGranted) {
		if (!PermissionUtils.needsLegacyStoragePermission()
						|| PermissionUtils.hasDownloadStoragePermission(this)) {
			onGranted.run();
			return;
		}
		pendingPermissionAction = onGranted;
		ActivityCompat.requestPermissions(
						this,
						PermissionUtils.downloadStoragePermissions(),
						PermissionUtils.REQUEST_STORAGE_PERMISSION);
	}

	private static final class QueueSheet {
		@NonNull
		private final ImageButton orderButton;
		@NonNull
		private final TextView emptyView;
		@NonNull
		private final RecyclerView recyclerView;
		@NonNull
		private final QueueAdapter adapter;
		@Nullable
		private BottomSheetBehavior<FrameLayout> behavior;
		private boolean scrollPending;

		private QueueSheet(@NonNull ImageButton orderButton,
		                   @NonNull TextView emptyView,
		                   @NonNull RecyclerView recyclerView,
		                   @NonNull QueueAdapter adapter) {
			this.orderButton = orderButton;
			this.emptyView = emptyView;
			this.recyclerView = recyclerView;
			this.adapter = adapter;
		}
	}
}
