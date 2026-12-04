package com.testtube.app.extractor;

import static com.testtube.app.extractor.FeedClient.FEED_POOL;
import static com.testtube.app.extractor.FeedClient.avatar;
import static com.testtube.app.extractor.FeedClient.mobile;
import static com.testtube.app.extractor.FeedClient.watchUrl;

import android.text.format.DateUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.tencent.mmkv.MMKV;
import com.testtube.app.AppSettings;
import com.testtube.app.extractor.FeedClient.FeedPage;
import com.testtube.app.extractor.youtube.ChannelRss;
import com.testtube.app.net.RequestPacer;
import com.testtube.app.util.Json;

import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import javax.xml.parsers.ParserConfigurationException;

/**
 * Subscriptions for channels followed in TestTube: each channel's RSS feed (cached, with the
 * extractor as fallback) merged newest first, then older uploads page by page from channel pages.
 */
final class ChannelFeeds {
	private static final String TAG = "ChannelFeeds";
	/** Max wait for channel feeds on page one; slow ones show their saved videos until next time. */
	private static final long FEED_WAIT_MS = 9_000L;
	private static final long FALLBACK_WAIT_MS = 8_000L;
	private static final int MAX_FALLBACK_CHANNELS = 6;
	/**
	 * How long a channel's videos count as fresh, like an RSS poll interval. Survives restarts so
	 * opening Subscriptions doesn't refetch everything.
	 */
	private static final long CHANNEL_CACHE_MS = 15 * 60_000L;
	/** Older entries still show while loading or when loading fails. */
	private static final long CHANNEL_CACHE_KEEP_MS = 7L * 24 * 60 * 60_000L;
	private static final String CHANNEL_STORE_ID = "testtube_channel_feeds";
	private static final long OLDER_BUDGET_MS = 25_000L;
	private static final int MAX_LOCAL_VIDEOS = 120;

	private ChannelFeeds() {
	}

	/**
	 * Latest uploads of {@code channels}, newest first; next pages go older. On page one
	 * {@code partial} gets the whole list again each time more channels answer (worker thread).
	 * @param continuation previous page's {@code next}, or null
	 * @param force refetch every channel (pull to refresh) instead of using recent results
	 */
	@NonNull
	static FeedPage page(@NonNull List<LocalSubscriptions.Channel> channels, @Nullable Object continuation,
	                     boolean force, @Nullable Consumer<List<FeedItem>> partial) throws IOException {
		return continuation instanceof LocalCursor cursor
						? olderLocalVideos(cursor)
						: loadLocalFeed(channels, force, partial);
	}

	/**
	 * @param time     upload time, {@link #UNKNOWN_TIME} until placed among the channel's videos
	 * @param dateText YouTube's wording ("2 days ago") for channel page videos where the time is a
	 *                 guess; null for feed entries, which have exact times
	 */
	private record RssVideo(@NonNull String id, @NonNull String title, @NonNull String author,
	                        @NonNull String channelId, long views, long time, boolean shortForm,
	                        @Nullable String dateText) {
		RssVideo withTime(long newTime) {
			return new RssVideo(id, title, author, channelId, views, newTime, shortForm, dateText);
		}
	}

	private static final long UNKNOWN_TIME = Long.MIN_VALUE;

	/**
	 * Paging state per channel (ones without older uploads dropped) plus everything loaded so far.
	 * An older page from one channel can still be newer than another's oldest, so every page resorts.
	 */
	private record LocalCursor(@NonNull Map<String, ChannelCursor> channels, @NonNull List<RssVideo> loaded) {
	}

	private record ChannelCursor(@Nullable ListLinkHandler tab, @Nullable Page page, @NonNull String name) {
	}

	private record CachedChannel(long loadedAt, @NonNull List<RssVideo> videos) {
	}

	/** Recent results per channel so reopening Subscriptions doesn't refetch everything. */
	private static final Map<String, CachedChannel> CHANNEL_CACHE = new ConcurrentHashMap<>();

	@Nullable
	private static CachedChannel cachedChannel(@NonNull String channelId) {
		CachedChannel cached = CHANNEL_CACHE.get(channelId);
		if (cached != null) return cached;
		try {
			String json = MMKV.mmkvWithID(CHANNEL_STORE_ID).decodeString(channelId, null);
			if (json == null) return null;
			cached = Json.GSON.fromJson(json, CachedChannel.class);
		} catch (RuntimeException e) {
			return null;
		}
		if (cached == null || cached.videos() == null
						|| System.currentTimeMillis() - cached.loadedAt() > CHANNEL_CACHE_KEEP_MS) {
			return null;
		}
		CHANNEL_CACHE.put(channelId, cached);
		return cached;
	}

	@NonNull
	private static List<RssVideo> channelVideos(@NonNull LocalSubscriptions.Channel channel)
					throws IOException, SAXException, ParserConfigurationException, ExtractionException {
		List<RssVideo> videos = fetchChannelFeed(channel);
		if (!videos.isEmpty()) {
			CachedChannel cached = new CachedChannel(System.currentTimeMillis(), videos);
			CHANNEL_CACHE.put(channel.id(), cached);
			try {
				MMKV.mmkvWithID(CHANNEL_STORE_ID).encode(channel.id(), Json.GSON.toJson(cached));
			} catch (RuntimeException ignored) {
				// only a cache
			}
		}
		return videos;
	}

	@NonNull
	private static FeedPage loadLocalFeed(@NonNull List<LocalSubscriptions.Channel> channels, boolean force,
	                                      @Nullable Consumer<List<FeedItem>> partial) throws IOException {
		long start = System.currentTimeMillis();
		// fresh videos per channel; channels that haven't answered show saved ones
		Map<String, List<RssVideo>> fresh = new LinkedHashMap<>();
		Map<String, List<RssVideo>> saved = new HashMap<>();
		ExecutorCompletionService<List<RssVideo>> done = new ExecutorCompletionService<>(FEED_POOL);
		Map<Future<List<RssVideo>>, LocalSubscriptions.Channel> pending = new HashMap<>();
		for (LocalSubscriptions.Channel channel : channels) {
			CachedChannel cached = cachedChannel(channel.id());
			if (cached != null && !force && start - cached.loadedAt() < CHANNEL_CACHE_MS) {
				fresh.put(channel.id(), cached.videos());
			} else {
				if (cached != null) saved.put(channel.id(), cached.videos());
				pending.put(done.submit(RequestPacer.inBackground(() -> channelVideos(channel))), channel);
			}
		}
		if (partial != null && (!fresh.isEmpty() || !saved.isEmpty())) {
			partial.accept(toFeedItems(merge(fresh, saved), MAX_LOCAL_VIDEOS));
		}
		// every answer updates the whole list, slow channels just slot in
		List<LocalSubscriptions.Channel> failed = new ArrayList<>();
		long limit = start + FEED_WAIT_MS;
		while (!pending.isEmpty()) {
			boolean changed = false;
			try {
				Future<List<RssVideo>> first = done.poll(Math.max(0L, limit - System.currentTimeMillis()),
								TimeUnit.MILLISECONDS);
				// the rest keeps loading and lands in the cache
				if (first == null) break;
				for (Future<List<RssVideo>> ready = first; ready != null; ready = done.poll()) {
					LocalSubscriptions.Channel channel = pending.remove(ready);
					if (channel == null) continue;
					try {
						List<RssVideo> videos = ready.get();
						if (videos.isEmpty()) {
							failed.add(channel);
						} else {
							fresh.put(channel.id(), videos);
							changed = true;
						}
					} catch (ExecutionException e) {
						Log.w(TAG, "channel feed failed", e);
						failed.add(channel);
					}
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			}
			if (partial != null && changed) partial.accept(toFeedItems(merge(fresh, saved), MAX_LOCAL_VIDEOS));
		}
		// retry failed or empty feeds through the extractor, in parallel
		if (!failed.isEmpty()) {
			Map<LocalSubscriptions.Channel, Future<List<RssVideo>>> fallbacks = new LinkedHashMap<>();
			for (LocalSubscriptions.Channel channel : failed.subList(0, Math.min(failed.size(), MAX_FALLBACK_CHANNELS))) {
				fallbacks.put(channel, FEED_POOL.submit(RequestPacer.inBackground(() -> videosFromExtractor(channel))));
			}
			long until = System.currentTimeMillis() + FALLBACK_WAIT_MS;
			for (Map.Entry<LocalSubscriptions.Channel, Future<List<RssVideo>>> fallback : fallbacks.entrySet()) {
				try {
					List<RssVideo> videos = fallback.getValue().get(Math.max(1L, until - System.currentTimeMillis()),
									TimeUnit.MILLISECONDS);
					if (!videos.isEmpty()) fresh.put(fallback.getKey().id(), videos);
				} catch (InterruptedException | ExecutionException | TimeoutException e) {
					Log.w(TAG, "extractor fallback failed", e);
				}
			}
		}
		List<RssVideo> all = merge(fresh, saved);
		// nothing loaded at all, that's an error not an empty list
		if (all.isEmpty() && !channels.isEmpty()) throw new IOException("no followed channel could be loaded");
		Map<String, ChannelCursor> older = new LinkedHashMap<>();
		for (LocalSubscriptions.Channel channel : channels) {
			older.put(channel.id(), new ChannelCursor(null, null, channel.name()));
		}
		return new FeedPage(toFeedItems(new ArrayList<>(all), MAX_LOCAL_VIDEOS), new LocalCursor(older, all), true, true);
	}

	/** Fresh videos plus saved ones of channels that haven't answered yet. */
	@NonNull
	private static List<RssVideo> merge(@NonNull Map<String, List<RssVideo>> fresh,
	                                    @NonNull Map<String, List<RssVideo>> saved) {
		List<RssVideo> out = new ArrayList<>();
		for (List<RssVideo> videos : fresh.values()) out.addAll(videos);
		for (Map.Entry<String, List<RssVideo>> entry : saved.entrySet()) {
			if (!fresh.containsKey(entry.getKey())) out.addAll(entry.getValue());
		}
		return out;
	}

	/**
	 * Gives undated videos a time from their neighbours in the channel's order: just above the next
	 * older one or just below the newer one. Using "now" put two day old videos at the top.
	 * @param newerThan time of the channel's oldest known video, or {@link #UNKNOWN_TIME}
	 */
	@NonNull
	private static List<RssVideo> placeUndated(@NonNull List<RssVideo> channelOrder, long newerThan) {
		List<RssVideo> out = new ArrayList<>(channelOrder);
		int i = 0;
		while (i < out.size()) {
			if (out.get(i).time() != UNKNOWN_TIME) {
				i++;
				continue;
			}
			// run of undated videos between a newer and an older dated one (either may be missing)
			int end = i;
			while (end < out.size() && out.get(end).time() == UNKNOWN_TIME) end++;
			long newer = i > 0 ? out.get(i - 1).time() : newerThan;
			long older = end < out.size() ? out.get(end).time() : UNKNOWN_TIME;
			int count = end - i;
			for (int r = 0; r < count; r++) {
				long time;
				if (newer != UNKNOWN_TIME && older != UNKNOWN_TIME) {
					time = newer - (newer - older) * (r + 1) / (count + 1);
				} else if (older != UNKNOWN_TIME) {
					time = older + 60_000L * (count - r);
				} else if (newer != UNKNOWN_TIME) {
					time = newer - 60_000L * (r + 1);
				} else {
					// nothing to go by: bottom, not top
					time = -60_000L * r;
				}
				out.set(i + r, out.get(i + r).withTime(time));
			}
			i = end;
		}
		return out;
	}

	@NonNull
	private static List<FeedItem> toFeedItems(@NonNull List<RssVideo> videos, int limit) {
		videos.sort((a, b) -> Long.compare(b.time(), a.time()));
		long now = System.currentTimeMillis();
		boolean shorts = AppSettings.showShorts();
		List<FeedItem> items = new ArrayList<>();
		for (RssVideo video : videos) {
			if (items.size() >= limit) break;
			if (video.shortForm() && !shorts) continue;
			// the channel's own feed has the creator's title and name
			Originals.get().remember(video.id(), video.title(), video.author());
			items.add(new FeedItem(FeedItem.Kind.VIDEO, watchUrl(video.id()), video.id(), video.title(),
							video.author(), mobile("https://www.youtube.com/channel/" + video.channelId()),
							FeedItem.thumbnailFor(video.id()), -1, video.views(),
							video.dateText() != null ? video.dateText()
											: DateUtils.getRelativeTimeSpanString(video.time(), now, DateUtils.MINUTE_IN_MILLIS,
											DateUtils.FORMAT_ABBREV_RELATIVE).toString(), false, video.shortForm(), null));
		}
		return items;
	}

	private record OlderRound(@NonNull String channelId, @Nullable ChannelCursor next,
	                          @NonNull List<RssVideo> videos) {
	}

	/** Next batch of older uploads, one page per channel, newest first. */
	@NonNull
	private static FeedPage olderLocalVideos(@NonNull LocalCursor cursor) {
		Map<String, Future<OlderRound>> pending = new LinkedHashMap<>();
		for (Map.Entry<String, ChannelCursor> entry : cursor.channels().entrySet()) {
			pending.put(entry.getKey(), FEED_POOL.submit(RequestPacer.inBackground(
							() -> olderRound(entry.getKey(), entry.getValue()))));
		}
		long deadline = System.currentTimeMillis() + OLDER_BUDGET_MS;
		Map<String, ChannelCursor> next = new LinkedHashMap<>();
		List<RssVideo> videos = new ArrayList<>(cursor.loaded());
		Set<String> known = new HashSet<>();
		for (RssVideo video : videos) known.add(video.id());
		for (Map.Entry<String, Future<OlderRound>> entry : pending.entrySet()) {
			try {
				OlderRound round = entry.getValue().get(Math.max(1L, deadline - System.currentTimeMillis()),
								TimeUnit.MILLISECONDS);
				// below the channel's oldest so far; exact feed times beat estimates
				long oldest = UNKNOWN_TIME;
				for (RssVideo video : videos) {
					if (video.channelId().equals(entry.getKey()) && (oldest == UNKNOWN_TIME || video.time() < oldest)) {
						oldest = video.time();
					}
				}
				for (RssVideo video : placeUndated(round.videos(), oldest)) {
					if (known.add(video.id())) videos.add(video);
				}
				if (round.next() != null) next.put(round.channelId(), round.next());
			} catch (TimeoutException e) {
				// timed out, retry next page
				entry.getValue().cancel(true);
				next.put(entry.getKey(), cursor.channels().get(entry.getKey()));
			} catch (InterruptedException | ExecutionException e) {
				Log.w(TAG, "older uploads failed id=" + entry.getKey(), e);
			}
		}
		return new FeedPage(toFeedItems(new ArrayList<>(videos), Integer.MAX_VALUE),
						next.isEmpty() ? null : new LocalCursor(next, videos), true, true);
	}

	@NonNull
	private static OlderRound olderRound(@NonNull String channelId, @NonNull ChannelCursor cursor)
					throws IOException, ExtractionException {
		ListLinkHandler tab = cursor.tab();
		String name = cursor.name();
		List<InfoItem> items;
		Page nextPage;
		if (tab == null) {
			ChannelInfo info = ChannelInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/channel/" + channelId);
			name = info.getName();
			AvatarCache.get().remember("https://www.youtube.com/channel/" + channelId, avatar(info.getAvatars()));
			for (ListLinkHandler candidate : info.getTabs()) {
				if (candidate.getContentFilters().contains(ChannelTabs.VIDEOS)) tab = candidate;
			}
			if (tab == null) return new OlderRound(channelId, null, List.of());
			ChannelTabInfo first = ChannelTabInfo.getInfo(ServiceList.YouTube, tab);
			items = first.getRelatedItems();
			nextPage = first.getNextPage();
		} else if (cursor.page() != null) {
			ListExtractor.InfoItemsPage<InfoItem> more = ChannelTabInfo.getMoreItems(ServiceList.YouTube, tab, cursor.page());
			items = more.getItems();
			nextPage = more.getNextPage();
		} else {
			return new OlderRound(channelId, null, List.of());
		}
		List<RssVideo> videos = new ArrayList<>();
		for (InfoItem item : items) {
			if (!(item instanceof StreamInfoItem stream) || stream.isShortFormContent()) continue;
			String id = YoutubeExtractor.getVideoId(stream.getUrl());
			if (id == null) continue;
			videos.add(new RssVideo(id, stream.getName(), name, channelId, stream.getViewCount(), timeOf(stream), false,
							stream.getTextualUploadDate()));
		}
		ChannelCursor next = nextPage != null && Page.isValid(nextPage) ? new ChannelCursor(tab, nextPage, name) : null;
		return new OlderRound(channelId, next, videos);
	}

	/** Upload time of a channel page video; live counts as now. */
	private static long timeOf(@NonNull StreamInfoItem stream) {
		if (stream.getStreamType() == StreamType.LIVE_STREAM || stream.getStreamType() == StreamType.AUDIO_LIVE_STREAM) {
			return System.currentTimeMillis();
		}
		return stream.getUploadDate() != null
						? stream.getUploadDate().offsetDateTime().toInstant().toEpochMilli()
						: UNKNOWN_TIME;
	}

	@NonNull
	private static List<RssVideo> videosFromExtractor(@NonNull LocalSubscriptions.Channel channel)
					throws IOException, ExtractionException {
		ChannelInfo info = ChannelInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/channel/" + channel.id());
		AvatarCache.get().remember("https://www.youtube.com/channel/" + channel.id(), avatar(info.getAvatars()));
		List<RssVideo> out = new ArrayList<>();
		for (ListLinkHandler tab : info.getTabs()) {
			if (!tab.getContentFilters().contains(ChannelTabs.VIDEOS)) continue;
			for (InfoItem item : ChannelTabInfo.getInfo(ServiceList.YouTube, tab).getRelatedItems()) {
				if (!(item instanceof StreamInfoItem stream) || stream.isShortFormContent()) continue;
				String id = YoutubeExtractor.getVideoId(stream.getUrl());
				if (id == null) continue;
				out.add(new RssVideo(id, stream.getName(), info.getName(), channel.id(), stream.getViewCount(),
								timeOf(stream), false, stream.getTextualUploadDate()));
				if (out.size() >= 10) break;
			}
			break;
		}
		LocalSubscriptions.get().rename(channel.id(), info.getName());
		return placeUndated(out, UNKNOWN_TIME);
	}

	/** Channel RSS through the same client, cookies, identity and pacing as every other request. */
	@NonNull
	private static List<RssVideo> fetchChannelFeed(@NonNull LocalSubscriptions.Channel channel)
					throws IOException, SAXException, ParserConfigurationException, ExtractionException {
		// never cached, a 15 min old feed misses the video that just went up
		org.schabi.newpipe.extractor.downloader.Response response = NewPipe.getDownloader()
						.get("https://www.youtube.com/feeds/videos.xml?channel_id=" + channel.id(),
										Map.of("Cache-Control", List.of("no-cache")));
		if (response.responseCode() != 200) {
			throw new IOException("channel feed answered HTTP " + response.responseCode());
		}
		return parseChannelFeed(new StringReader(response.responseBody()), channel);
	}

	@NonNull
	private static List<RssVideo> parseChannelFeed(@NonNull Reader reader,
	                                               @NonNull LocalSubscriptions.Channel channel)
					throws IOException, SAXException, ParserConfigurationException {
		ChannelRss.Feed feed = ChannelRss.parse(reader, channel.name());
		List<RssVideo> out = new ArrayList<>(feed.entries().size());
		for (ChannelRss.Entry entry : feed.entries()) {
			out.add(new RssVideo(entry.videoId(), entry.title(), entry.author(), channel.id(), entry.views(),
							entry.publishedMs(), entry.shortForm(), null));
		}
		LocalSubscriptions.get().rename(channel.id(), feed.author());
		return out;
	}

	@NonNull
	static LocalSubscriptions.Channel lookup(@NonNull String input)
					throws IOException, ExtractionException {
		String url = input.trim();
		if (url.startsWith("@")) url = "https://www.youtube.com/" + url;
		else if (!url.contains("/") && !url.contains(".")) url = "https://www.youtube.com/@" + url;
		else if (!url.startsWith("http")) url = "https://" + url;
		ChannelInfo info = ChannelInfo.getInfo(ServiceList.YouTube, url);
		AvatarCache.get().remember("https://www.youtube.com/channel/" + info.getId(), avatar(info.getAvatars()));
		return new LocalSubscriptions.Channel(info.getId(), info.getName() == null ? "" : info.getName());
	}
}
