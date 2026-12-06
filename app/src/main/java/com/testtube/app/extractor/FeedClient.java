package com.testtube.app.extractor;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParserException;
import com.grack.nanojson.JsonWriter;
import com.tencent.mmkv.MMKV;
import com.testtube.app.AppSettings;
import com.testtube.app.Constant;
import com.testtube.app.extractor.youtube.OEmbed;
import com.testtube.app.extractor.youtube.WatchPage;
import com.testtube.app.net.RequestPacer;
import com.testtube.app.util.Threads;

import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.channel.ChannelInfoItem;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem;
import org.schabi.newpipe.extractor.search.SearchExtractor;
import org.schabi.newpipe.extractor.services.youtube.InnertubeClientRequestInfo;
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.StreamType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Home, Subscriptions, search and suggestions straight from InnerTube (with account cookies when
 * signed in) as {@link FeedItem}s. Posts and ads skipped, Shorts too unless enabled. Followed
 * channels' feed is {@link ChannelFeeds}, the Shorts tab {@link ShortsFeed}, comments
 * {@link CommentClient}.
 */
public final class FeedClient {
	public enum Feed {
		HOME("FEwhat_to_watch"),
		SUBSCRIPTIONS("FEsubscriptions");

		@NonNull
		final String browseId;

		Feed(@NonNull String browseId) {
			this.browseId = browseId;
		}
	}

	/** @param next next page token, null at the end */
	/** @param whole items are everything so far and replace the list instead of appending */
	public record FeedPage(@NonNull List<FeedItem> items, @Nullable Object next, boolean signedIn,
	                       boolean whole) {
		public FeedPage(@NonNull List<FeedItem> items, @Nullable Object next, boolean signedIn) {
			this(items, next, signedIn, false);
		}
	}

	/** A cancellable request. */
	public static final class Call {
		@NonNull
		public final CompletableFuture<FeedPage> result = new CompletableFuture<>();
		@Nullable
		private volatile ExtractionSession session;
		private volatile boolean cancelled;

		public void cancel() {
			cancelled = true;
			ExtractionSession current = session;
			if (current != null) current.cancel();
			result.cancel(false);
		}
	}

	@FunctionalInterface
	private interface Load {
		@NonNull
		FeedPage run(boolean signedIn) throws IOException, ExtractionException;
	}

	@NonNull
	private final DownloaderImpl downloader;
	@NonNull
	private final NativeAuth auth;
	@NonNull
	private final Executor executor;
	@NonNull
	private final AccountTasks tasks;

	public FeedClient(@NonNull DownloaderImpl downloader, @NonNull NativeAuth auth, @NonNull Executor executor) {
		this.downloader = downloader;
		this.auth = auth;
		this.executor = executor;
		tasks = new AccountTasks(downloader, auth, executor);
	}

	public boolean isSignedIn() {
		return auth.isSignedIn();
	}

	/** {@link NativeAuth#wasSignedIn()}: no WebView, for the first screen. */
	public boolean wasSignedIn() {
		return auth.wasSignedIn();
	}

	/** @param continuation previous page token, or null for the first */
	@NonNull
	public Call browse(@NonNull Feed feed, @Nullable String continuation) {
		return run(signedIn -> {
			if (feed == Feed.HOME) return homePage(continuation, signedIn);
			FeedPage page = browsePage(feed, continuation, null);
			FeedItem.sortByUploadDate(page.items());
			if (signedIn) rememberSubscribed(page.items());
			return page;
		});
	}

	/**
	 * Home minus followed/subscribed channels (that's Subscriptions), max two videos per channel.
	 * Topped up with related videos if too little is left.
	 */
	@NonNull
	private FeedPage homePage(@Nullable String continuation, boolean signedIn)
					throws IOException, ExtractionException {
		Set<String> known = knownChannels();
		if (continuation != null && continuation.startsWith(DISCOVER_PREFIX)) {
			// past YouTube's pages, keep following related videos
			List<String> seeds = List.of(continuation.substring(DISCOVER_PREFIX.length()).split(","));
			List<FeedItem> more = discover(known, seeds);
			return new FeedPage(more, more.isEmpty() ? null : discoverToken(more), signedIn);
		}
		// Signed out, YouTube's Home is often empty, and finding that out takes up to three requests
		// before discover can even start. If it was empty last time, discover starts right away
		// alongside them and is used only if Home is empty again.
		boolean guestFirstPage = !signedIn && continuation == null;
		Future<List<FeedItem>> early = guestFirstPage && MMKV.defaultMMKV().decodeBool(KEY_GUEST_HOME_EMPTY, false)
						? startDiscover(known) : null;
		FeedPage page;
		try {
			page = browsePage(Feed.HOME, continuation, null);
			if (page.items().isEmpty() && guestFirstPage) {
				// signed out Home can be empty without visitor data, retry with it
				String visitor = visitorData();
				if (visitor != null) page = browsePage(Feed.HOME, null, visitor);
			}
		} catch (IOException | ExtractionException | RuntimeException e) {
			if (early != null) early.cancel(true);
			throw e;
		}
		if (guestFirstPage) MMKV.defaultMMKV().encode(KEY_GUEST_HOME_EMPTY, page.items().isEmpty());
		if (early != null && !page.items().isEmpty()) {
			early.cancel(true);
			early = null;
		}
		List<FeedItem> items = curate(page.items(), known);
		Object next = page.next();
		// first page shows whatever it has, the list asks for more right away. Later pages get topped
		// up so scrolling doesn't stall on empty ones.
		int wanted = continuation == null ? 1 : HOME_MIN_PAGE;
		for (int i = 0; i < MAX_EXTRA_PAGES && items.size() < wanted && next instanceof String token; i++) {
			FeedPage more = browsePage(Feed.HOME, token, null);
			items.addAll(curate(more.items(), known));
			next = more.next();
		}
		if (continuation == null && items.isEmpty()) {
			Set<String> urls = new HashSet<>();
			for (FeedItem item : items) urls.add(item.url());
			List<FeedItem> discovered = early != null ? awaitDiscover(early) : discover(known, List.of());
			for (FeedItem item : discovered) {
				if (urls.add(item.url())) items.add(item);
			}
			Collections.shuffle(items);
		}
		// Home had videos after all (a later page): the early discover isn't needed
		if (early != null) early.cancel(true);
		// after the last page, related videos
		return new FeedPage(items, next != null ? next : discoverToken(items), page.signedIn());
	}

	@NonNull
	private static String discoverToken(@NonNull List<FeedItem> shown) {
		List<String> ids = new ArrayList<>();
		for (FeedItem item : shown) {
			if (item.videoId() != null) ids.add(item.videoId());
		}
		Collections.shuffle(ids);
		return DISCOVER_PREFIX + String.join(",", ids.subList(0, Math.min(ids.size(), DISCOVER_SEEDS)));
	}

	/** Drops known channels, caps videos per channel at MAX_PER_CHANNEL. */
	@NonNull
	private static List<FeedItem> curate(@NonNull List<FeedItem> items, @NonNull Set<String> known) {
		List<FeedItem> out = new ArrayList<>();
		Map<String, Integer> perChannel = new HashMap<>();
		for (FeedItem item : items) {
			if (isKnown(item, known)) continue;
			String channel = item.author() == null ? "" : item.author();
			if (!channel.isEmpty() && perChannel.merge(channel, 1, Integer::sum) > MAX_PER_CHANNEL) continue;
			out.add(item);
		}
		return out;
	}

	private static boolean isKnown(@NonNull FeedItem item, @NonNull Set<String> known) {
		String id = LocalSubscriptions.channelIdOf(item.authorUrl());
		if (id != null && known.contains(id)) return true;
		return item.author() != null && known.contains(item.author().trim().toLowerCase(Locale.ROOT));
	}

	@NonNull
	private static Set<String> knownChannels() {
		Set<String> known = new HashSet<>();
		for (LocalSubscriptions.Channel channel : LocalSubscriptions.get().all()) {
			known.add(channel.id());
			if (!channel.name().isBlank()) known.add(channel.name().trim().toLowerCase(Locale.ROOT));
		}
		Set<String> saved = MMKV.defaultMMKV().decodeStringSet(KEY_SUBSCRIBED, null);
		if (saved != null) known.addAll(saved);
		return known;
	}

	private static void rememberSubscribed(@NonNull List<FeedItem> items) {
		MMKV store = MMKV.defaultMMKV();
		Set<String> saved = new HashSet<>();
		Set<String> old = store.decodeStringSet(KEY_SUBSCRIBED, null);
		if (old != null) saved.addAll(old);
		for (FeedItem item : items) {
			String id = LocalSubscriptions.channelIdOf(item.authorUrl());
			if (id != null) saved.add(id);
			if (item.author() != null && !item.author().isBlank()) {
				saved.add(item.author().trim().toLowerCase(Locale.ROOT));
			}
		}
		if (saved.size() <= MAX_REMEMBERED) store.encode(KEY_SUBSCRIBED, saved);
	}

	@NonNull
	private static FeedPage browsePage(@NonNull Feed feed, @Nullable String continuation,
	                                   @Nullable String visitorData) throws IOException, ExtractionException {
		return browsePage(feed, continuation, visitorData, new FeedWalker());
	}

	@NonNull
	static FeedPage browsePage(@NonNull Feed feed, @Nullable String continuation,
	                           @Nullable String visitorData, @NonNull FeedWalker parser)
					throws IOException, ExtractionException {
		Localization localization = NewPipe.getPreferredLocalization();
		ContentCountry country = NewPipe.getPreferredContentCountry();
		JsonObject root = YoutubeParsingHelper.prepareDesktopJsonBuilder(localization, country)
						.value(continuation == null ? "browseId" : "continuation",
										continuation == null ? feed.browseId : continuation)
						.done();
		if (visitorData != null) {
			JsonObject context = root.getObject("context");
			JsonObject client = context == null ? null : context.getObject("client");
			if (client != null) client.put("visitorData", visitorData);
		}
		byte[] body = JsonWriter.string(root).getBytes(StandardCharsets.UTF_8);
		JsonObject response = YoutubeParsingHelper.getJsonPostResponse("browse", body, localization);
		parser.walk(response, 0);
		return new FeedPage(parser.items, parser.continuation, false);
	}

	@Nullable
	static String visitorData() {
		try {
			InnertubeClientRequestInfo info = InnertubeClientRequestInfo.ofWebClient();
			info.clientInfo.clientVersion = YoutubeParsingHelper.getClientVersion();
			return YoutubeParsingHelper.getVisitorDataFromInnertube(info, Localization.DEFAULT,
							ContentCountry.DEFAULT, YoutubeParsingHelper.getYouTubeHeaders(),
							YoutubeParsingHelper.YOUTUBEI_V1_URL, null, false);
		} catch (Exception e) {
			return null;
		}
	}

	private static final String KEY_SUBSCRIBED = "subscribed_channels";
	private static final int MAX_REMEMBERED = 1500;
	private static final int MAX_PER_CHANNEL = 2;
	private static final int HOME_MIN_PAGE = 6;
	private static final int MAX_EXTRA_PAGES = 2;
	/** Prefix of our own Home continuation, followed by seed ids. */
	private static final String DISCOVER_PREFIX = "testtube:discover:";
	private static final int DISCOVER_SEEDS = 3;
	private static final int DISCOVER_TARGET = 40;
	private static final String TAG = "FeedClient";
	private static final int RELATED_LOOKUPS = 4;
	/** Max wait for the watch screen's extra suggestions. */
	private static final long RELATED_WAIT_MS = 9_000L;
	/** Home's discover lookups, all at once; the pacer limits how many requests really run. */
	private static final ExecutorService DISCOVER_POOL = Threads.unbounded("home-discover");
	private static final long DISCOVER_WAIT_MS = 8_000L;
	/** Whether signed-out Home came back empty last time (see homePage). */
	private static final String KEY_GUEST_HOME_EMPTY = "guest_home_empty";
	/** A few channel or suggestion lookups at a time, as background requests for the pacer. */
	static final ExecutorService FEED_POOL = Threads.fixed("channel-feed", 4);

	/** Random picks from recent history: ids for related lookups, titles to search. */
	public record Taste(@NonNull List<String> videoIds, @NonNull List<String> titles) {
	}

	@NonNull
	private volatile Supplier<Taste> taste = () -> new Taste(List.of(), List.of());

	public void setTaste(@NonNull Supplier<Taste> taste) {
		this.taste = taste;
	}

	@NonNull
	private volatile Supplier<List<String>> generalQueries = List::of;

	public void setGeneralQueries(@NonNull Supplier<List<String>> queries) {
		this.generalQueries = queries;
	}

	/** History picks; none if reading them fails. */
	@NonNull
	private Taste currentTaste() {
		try {
			return taste.get();
		} catch (RuntimeException e) {
			return new Taste(List.of(), List.of());
		}
	}

	/**
	 * Related videos of the seeds (or history) minus known channels, shuffled. Fills Home when
	 * YouTube's feed is empty, mostly known channels, or done.
	 */
	@NonNull
	private List<FeedItem> discover(@NonNull Set<String> known, @NonNull List<String> seeds) {
		Taste current = currentTaste();
		List<String> sources = seeds.isEmpty() || seeds.get(0).isEmpty() ? current.videoIds() : seeds;
		// all lookups at once instead of one after another (the pacer still caps how many run)
		List<Callable<List<FeedItem>>> lookups = new ArrayList<>();
		for (String videoId : sources) lookups.add(() -> relatedItems(videoId));
		for (String title : current.titles()) {
			String query = firstWords(title, 5);
			lookups.add(() -> searchVideos(query));
		}
		List<FeedItem> pool = new ArrayList<>(runAll(lookups));
		if (pool.size() < DISCOVER_TARGET) {
			// no or little history: general topics, also in parallel
			List<String> general = new ArrayList<>(generalQueries.get());
			Collections.shuffle(general);
			List<Callable<List<FeedItem>>> searches = new ArrayList<>();
			for (String query : general.subList(0, Math.min(general.size(), 3))) {
				searches.add(() -> searchVideos(query));
			}
			pool.addAll(runAll(searches));
		}
		Collections.shuffle(pool);
		List<FeedItem> out = curate(pool, known);
		return out.size() > DISCOVER_TARGET ? out.subList(0, DISCOVER_TARGET) : out;
	}

	/** Starts {@link #discover} for Home's first page on another thread. */
	@NonNull
	private Future<List<FeedItem>> startDiscover(@NonNull Set<String> known) {
		ExtractionSession session = downloader.currentSession();
		boolean background = RequestPacer.isBackground();
		Callable<List<FeedItem>> work = () -> downloader.withExtractionSession(() -> discover(known, List.of()), session);
		Callable<List<FeedItem>> task = background ? RequestPacer.<List<FeedItem>>inBackground(work::call) : work;
		return DISCOVER_POOL.submit(task);
	}

	@NonNull
	private static List<FeedItem> awaitDiscover(@NonNull Future<List<FeedItem>> early) {
		try {
			return early.get(DISCOVER_WAIT_MS * 2, TimeUnit.MILLISECONDS);
		} catch (InterruptedException e) {
			early.cancel(true);
			Thread.currentThread().interrupt();
			return List.of();
		} catch (ExecutionException | TimeoutException | CancellationException e) {
			early.cancel(true);
			return List.of();
		}
	}

	/**
	 * Runs lookups in parallel with the caller's session and pacer priority; failed ones are
	 * skipped, slow ones dropped after {@link #DISCOVER_WAIT_MS}.
	 */
	@NonNull
	private List<FeedItem> runAll(@NonNull List<Callable<List<FeedItem>>> lookups) {
		if (lookups.isEmpty()) return List.of();
		ExtractionSession session = downloader.currentSession();
		boolean background = RequestPacer.isBackground();
		List<Callable<List<FeedItem>>> wrapped = new ArrayList<>(lookups.size());
		for (Callable<List<FeedItem>> lookup : lookups) {
			Callable<List<FeedItem>> inSession = () -> downloader.withExtractionSession(() -> {
				try {
					return lookup.call();
				} catch (IOException | ExtractionException e) {
					throw e;
				} catch (Exception e) {
					throw new IOException(e);
				}
			}, session);
			Callable<List<FeedItem>> task = background ? RequestPacer.<List<FeedItem>>inBackground(inSession::call) : inSession;
			wrapped.add(task);
		}
		List<FeedItem> out = new ArrayList<>();
		try {
			for (Future<List<FeedItem>> future : DISCOVER_POOL.invokeAll(wrapped, DISCOVER_WAIT_MS, TimeUnit.MILLISECONDS)) {
				if (future.isCancelled()) continue;
				try {
					out.addAll(future.get());
				} catch (ExecutionException ignored) {
					// skip failed lookups, the others may still work
				}
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		return out;
	}

	@NonNull
	static String firstWords(@NonNull String text, int count) {
		String[] words = text.trim().split("\\s+");
		return String.join(" ", Arrays.copyOf(words, Math.min(words.length, count)));
	}

	@NonNull
	private static List<FeedItem> searchVideos(@NonNull String query) throws IOException, ExtractionException {
		SearchExtractor extractor = ServiceList.YouTube.getSearchExtractor(query);
		extractor.fetchPage();
		List<FeedItem> out = new ArrayList<>();
		for (InfoItem item : extractor.getInitialPage().getItems()) {
			FeedItem converted = convert(item);
			if (converted != null && converted.kind() == FeedItem.Kind.VIDEO) out.add(converted);
		}
		return out;
	}

	/**
	 * Latest uploads of local follows, newest first; next pages go older. On page one
	 * {@code partial} gets the whole list again each time more channels answer (worker thread).
	 * @param continuation previous page's {@code next}, or null
	 * @param force refetch every channel (pull to refresh) instead of using recent results
	 */
	@NonNull
	public Call localSubscriptions(@NonNull List<LocalSubscriptions.Channel> channels,
	                               @Nullable Object continuation, boolean force,
	                               @Nullable Consumer<List<FeedItem>> partial) {
		return run(signedIn -> ChannelFeeds.page(channels, continuation, force, partial));
	}

	/** Finds the channel behind a link, @handle or channel id. */
	@NonNull
	public CompletableFuture<LocalSubscriptions.Channel> resolveChannel(@NonNull String input) {
		String id = LocalSubscriptions.channelIdOf(input);
		if (id != null) return CompletableFuture.completedFuture(new LocalSubscriptions.Channel(id, ""));
		return tasks.submit(false, () -> ChannelFeeds.lookup(input));
	}

	/**
	 * A video's suggestions from YouTube's "next" response, most related first: the TV app's,
	 * the web page's if it has none. The page's {@code next} continues the same list
	 * ({@link #moreRelated}).
	 */
	@NonNull
	public Call related(@NonNull String videoId) {
		return run(signedIn -> relatedPage(videoId, null, signedIn));
	}

	/** The next page of a video's own suggestions. @param continuation previous page's {@code next} */
	@NonNull
	public Call moreRelated(@NonNull String videoId, @NonNull String continuation) {
		return run(signedIn -> relatedPage(videoId, continuation, signedIn));
	}

	/**
	 * When a video's own suggestions run out: suggestions of the first few, in order so the most
	 * related lead, minus what's shown.
	 */
	@NonNull
	public Call relatedOf(@NonNull List<String> seedIds, @NonNull Set<String> exclude) {
		return run(signedIn -> {
			List<Future<List<FeedItem>>> lookups = new ArrayList<>();
			for (String seed : seedIds.subList(0, Math.min(seedIds.size(), RELATED_LOOKUPS))) {
				lookups.add(FEED_POOL.submit(() -> relatedItems(seed)));
			}
			Set<String> seen = new HashSet<>(exclude);
			List<FeedItem> out = new ArrayList<>();
			long until = System.currentTimeMillis() + RELATED_WAIT_MS;
			for (Future<List<FeedItem>> lookup : lookups) {
				try {
					for (FeedItem item : lookup.get(Math.max(1L, until - System.currentTimeMillis()), TimeUnit.MILLISECONDS)) {
						if (item.videoId() != null && seen.add(item.videoId())) out.add(item);
					}
				} catch (InterruptedException | ExecutionException | TimeoutException e) {
					Log.w(TAG, "more suggestions failed", e);
				}
			}
			return new FeedPage(out, null, signedIn);
		});
	}

	/** The TV app's suggestions for the video, the web page's if it has none. */
	@NonNull
	private static List<FeedItem> relatedItems(@NonNull String videoId) throws IOException, ExtractionException {
		FeedPage tv = TvSuggestions.first(videoId, false);
		if (tv != null) return tv.items();
		return relatedItems(videoId, nextResponse(videoId));
	}

	/**
	 * The TV app's suggestions first: asked for signed out, they follow the video rather than the
	 * account. The web page's if the TV app has none.
	 */
	@NonNull
	private static FeedPage relatedPage(@NonNull String videoId, @Nullable String continuation, boolean signedIn)
					throws IOException, ExtractionException {
		if (continuation == null) {
			FeedPage tv = TvSuggestions.first(videoId, signedIn);
			return tv != null ? tv : suggestions(videoId, nextResponse(videoId), signedIn);
		}
		if (TvSuggestions.isToken(continuation)) return TvSuggestions.more(videoId, continuation, signedIn);
		// only the appended suggestions come back
		FeedWalker parser = new FeedWalker();
		parser.walk(nextContinuation(continuation), 0);
		return new FeedPage(onlyRelated(videoId, parser.items), parser.continuation, signedIn);
	}

	/** The suggestions part of a watch page; null if YouTube sent none. */
	@Nullable
	private static JsonObject secondaryResults(@NonNull JsonObject response) {
		JsonObject secondary = response.getObject("contents").getObject("twoColumnWatchNextResults")
						.getObject("secondaryResults");
		return secondary.isEmpty() ? null : secondary;
	}

	@NonNull
	private static JsonObject nextContinuation(@NonNull String continuation) throws IOException, ExtractionException {
		Localization localization = NewPipe.getPreferredLocalization();
		ContentCountry country = NewPipe.getPreferredContentCountry();
		byte[] body = JsonWriter.string(YoutubeParsingHelper.prepareDesktopJsonBuilder(localization, country)
						.value("continuation", continuation).done()).getBytes(StandardCharsets.UTF_8);
		return YoutubeParsingHelper.getJsonPostResponse("next", body, localization);
	}

	/** YouTube's watch page data for a video: its details and suggestions. */
	@NonNull
	private static JsonObject nextResponse(@NonNull String videoId) throws IOException, ExtractionException {
		Localization localization = NewPipe.getPreferredLocalization();
		ContentCountry country = NewPipe.getPreferredContentCountry();
		byte[] body = JsonWriter.string(YoutubeParsingHelper.prepareDesktopJsonBuilder(localization, country)
						.value("videoId", videoId).done()).getBytes(StandardCharsets.UTF_8);
		return YoutubeParsingHelper.getJsonPostResponse("next", body, localization);
	}

	@NonNull
	private static List<FeedItem> relatedItems(@NonNull String videoId, @NonNull JsonObject response) {
		return suggestions(videoId, response, false).items();
	}

	/**
	 * The suggestions on a watch page in YouTube's order, with the token for more of them. The video
	 * YouTube itself would autoplay next comes first.
	 */
	@NonNull
	private static FeedPage suggestions(@NonNull String videoId, @NonNull JsonObject response, boolean signedIn) {
		JsonObject secondary = secondaryResults(response);
		FeedWalker parser = new FeedWalker();
		parser.walk(secondary != null ? secondary : response, 0);
		List<FeedItem> items = onlyRelated(videoId, parser.items);
		String autoplay = WatchPage.autoplayId(response);
		if (autoplay != null) {
			for (int i = 1; i < items.size(); i++) {
				if (autoplay.equals(items.get(i).videoId())) {
					items.add(0, items.remove(i));
					break;
				}
			}
		}
		// a token from elsewhere on the page (comments) isn't more suggestions
		return new FeedPage(items, secondary != null ? parser.continuation : null, signedIn);
	}

	/** Videos only: no Shorts under the player, not the video itself. */
	@NonNull
	private static List<FeedItem> onlyRelated(@NonNull String videoId, @NonNull List<FeedItem> items) {
		List<FeedItem> out = new ArrayList<>();
		for (FeedItem item : items) {
			// no Shorts under the player
			if (item.kind() == FeedItem.Kind.VIDEO && !item.shortForm() && !videoId.equals(item.videoId())) {
				out.add(item);
			}
		}
		return out;
	}

	/**
	 * A Shorts tab page mixed from Home, followed channels' Shorts tabs and searches for history
	 * topics.
	 * @param continuation previous page's {@code next}, or null for the first
	 */
	@NonNull
	public Call shorts(@Nullable Object continuation) {
		return run(signedIn -> ShortsFeed.page(continuation, currentTaste(), generalQueries.get(), signedIn));
	}
	/** @param page previous result's page, or null for the first */
	@NonNull
	public Call search(@NonNull String query, @Nullable Page page) {
		return run(signedIn -> searchPage(query, page, signedIn));
	}

	/**
	 * What the search box shows. A pasted video link shows that video first with its related videos
	 * under it; YouTube's search knows nothing about links. Anything else is a normal search.
	 * @param next previous page's {@code next}, or null for the first
	 */
	@NonNull
	public Call searchBox(@NonNull String query, @Nullable Object next) {
		String link = next == null ? SearchLinks.find(query) : null;
		String videoId = link != null ? SearchLinks.videoId(link) : null;
		if (videoId != null) {
			return run(signedIn -> {
				FeedPage linked = linkedVideo(videoId, signedIn);
				// removed or private: nothing to show for the link, so search the text like before
				return linked != null ? linked : searchPage(query, null, signedIn);
			});
		}
		return search(query, next instanceof Page page ? page : null);
	}

	@NonNull
	private FeedPage searchPage(@NonNull String query, @Nullable Page page, boolean signedIn)
					throws IOException, ExtractionException {
		SearchExtractor extractor = ServiceList.YouTube.getSearchExtractor(query);
		ListExtractor.InfoItemsPage<InfoItem> result;
		if (page == null) {
			extractor.fetchPage();
			result = extractor.getInitialPage();
		} else {
			result = extractor.getPage(page);
		}
		List<FeedItem> items = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		for (InfoItem item : result.getItems()) {
			FeedItem converted = convert(item);
			if (converted != null && seen.add(converted.url())) items.add(converted);
		}
		return new FeedPage(items, result.hasNextPage() ? result.getNextPage() : null, signedIn);
	}

	/** A linked video's own row from its watch page, then its related videos. Null if it can't be shown. */
	@Nullable
	private static FeedPage linkedVideo(@NonNull String videoId, boolean signedIn) throws IOException, ExtractionException {
		JsonObject response = nextResponse(videoId);
		WatchPage.Summary page = WatchPage.parse(response);
		if (page == null) return null;
		List<FeedItem> items = new ArrayList<>();
		items.add(new FeedItem(FeedItem.Kind.VIDEO, watchUrl(videoId), videoId, page.title(), page.channelName(),
						page.channelUrl(), FeedItem.thumbnailFor(videoId), -1, page.views(), page.published(), page.live(),
						false, page.avatarUrl() != null ? YoutubeParsingHelper.fixThumbnailUrl(page.avatarUrl()) : null));
		items.addAll(relatedItems(videoId, response));
		return new FeedPage(items, null, signedIn);
	}

	@NonNull
	private Call run(@NonNull Load load) {
		Call call = new Call();
		try {
			executor.execute(() -> {
				if (call.cancelled) return;
				try {
					AuthContext context = auth.current(true);
					ExtractionSession session = new ExtractionSession(context);
					call.session = session;
					if (call.cancelled) {
						session.cancel();
						return;
					}
					FeedPage page = downloader.withExtractionSession(() -> load.run(context.loggedIn()), session);
					call.result.complete(page);
				} catch (Throwable error) {
					call.result.completeExceptionally(call.cancelled ? new CancellationException() : error);
				}
			});
		} catch (RuntimeException rejected) {
			call.result.completeExceptionally(new CompletionException(rejected));
		}
		return call;
	}

	@Nullable
	static FeedItem convert(@NonNull InfoItem item) {
		return convert(item, AppSettings.showShorts());
	}

	@Nullable
	static FeedItem convert(@NonNull InfoItem item, boolean shorts) {
		if (item instanceof StreamInfoItem stream) {
			if (stream.isShortFormContent() && !shorts) return null;
			String videoId = YoutubeExtractor.getVideoId(stream.getUrl());
			if (videoId == null) return null;
			StreamType type = stream.getStreamType();
			return new FeedItem(FeedItem.Kind.VIDEO, watchUrl(videoId), videoId, stream.getName(),
							stream.getUploaderName(), mobile(stream.getUploaderUrl()), FeedItem.thumbnailFor(videoId),
							stream.getDuration(), stream.getViewCount(), stream.getTextualUploadDate(),
							isLive(type), stream.isShortFormContent(), avatar(stream.getUploaderAvatars()));
		}
		if (item instanceof ChannelInfoItem channel) {
			return new FeedItem(FeedItem.Kind.CHANNEL, mobile(channel.getUrl()), null, channel.getName(),
							null, null, image(channel.getThumbnails()), -1L, channel.getSubscriberCount(),
							null, false);
		}
		if (item instanceof PlaylistInfoItem playlist) {
			return new FeedItem(FeedItem.Kind.PLAYLIST, mobile(playlist.getUrl()), null, playlist.getName(),
							playlist.getUploaderName(), mobile(playlist.getUploaderUrl()),
							image(playlist.getThumbnails()), -1L, playlist.getStreamCount(), null, false);
		}
		return null;
	}

	static boolean isLive(@Nullable StreamType type) {
		return type == StreamType.LIVE_STREAM || type == StreamType.AUDIO_LIVE_STREAM;
	}

	@NonNull
	static String watchUrl(@NonNull String videoId) {
		return Constant.HOME_URL + "/watch?v=" + videoId;
	}

	/** We open YouTube pages on the mobile site. */
	@Nullable
	public static String mobile(@Nullable String url) {
		if (url == null || url.isBlank()) return null;
		return url.replaceFirst("^https?://(www\\.)?youtube\\.com", Constant.HOME_URL);
	}

	/** Smallest image still sharp in a row, else the largest. */
	@Nullable
	static String image(@Nullable List<Image> images) {
		if (images == null || images.isEmpty()) return null;
		Image best = null;
		Image largest = null;
		for (Image image : images) {
			if (largest == null || image.getWidth() > largest.getWidth()) largest = image;
			if (image.getWidth() >= 176 && (best == null || image.getWidth() < best.getWidth())) best = image;
		}
		Image chosen = best != null ? best : largest;
		return chosen != null ? chosen.getUrl() : null;
	}

	/** Channel avatar for rows, or null. */
	@Nullable
	static String avatar(@Nullable List<Image> images) {
		if (images == null || images.isEmpty()) return null;
		Image largest = null;
		for (Image image : images) {
			if (image == null || image.getUrl() == null || image.getUrl().isBlank()) continue;
			if (largest == null || image.getWidth() > largest.getWidth()) largest = image;
		}
		return largest != null ? AvatarCache.rowSize(largest.getUrl()) : null;
	}

	/** Loads a channel's avatar (blocking), for rows whose source has none (local follows from RSS). */
	@Nullable
	public String channelAvatar(@NonNull String channelUrl) throws IOException, ExtractionException {
		String url = channelUrl.trim().replaceFirst("^https?://(m\\.|www\\.)?youtube\\.com", "https://www.youtube.com");
		if (!url.startsWith("https://www.youtube.com/")) return null;
		// background, a missing avatar must never hold up its list
		ExtractionSession session = new ExtractionSession(auth.current(true)).setBackground(true);
		return downloader.withExtractionSession(() -> {
			ChannelInfo info = ChannelInfo.getInfo(ServiceList.YouTube, url);
			String avatar = avatar(info.getAvatars());
			// rows may link by id instead of handle
			AvatarCache.get().remember("https://www.youtube.com/channel/" + info.getId(), avatar);
			return avatar;
		}, session);
	}

	/**
	 * Title and channel name as the creator wrote them. oEmbed gives them untranslated, search and
	 * browse don't. Background work so it waits for the user. Null when YouTube won't say (embedding
	 * off, removed).
	 */
	@Nullable
	public Originals.Original originals(@NonNull String videoId) throws IOException, ExtractionException {
		ExtractionSession session = new ExtractionSession(auth.current(true)).setBackground(true);
		return downloader.withExtractionSession(() -> {
			org.schabi.newpipe.extractor.downloader.Response response = NewPipe.getDownloader()
							.get("https://www.youtube.com/oembed?format=json&url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D"
											+ videoId);
			if (response.responseCode() != 200) return null;
			try {
				OEmbed.Names names = OEmbed.parse(response.responseBody());
				return names != null ? new Originals.Original(names.title(), names.author()) : null;
			} catch (JsonParserException e) {
				throw new IOException("unreadable oEmbed answer", e);
			}
		}, session);
	}
}
