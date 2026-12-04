package com.testtube.app.extractor;

import static com.testtube.app.extractor.FeedClient.FEED_POOL;
import static com.testtube.app.extractor.FeedClient.avatar;
import static com.testtube.app.extractor.FeedClient.browsePage;
import static com.testtube.app.extractor.FeedClient.convert;
import static com.testtube.app.extractor.FeedClient.firstWords;
import static com.testtube.app.extractor.FeedClient.visitorData;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonWriter;
import com.testtube.app.extractor.FeedClient.Feed;
import com.testtube.app.extractor.FeedClient.FeedPage;

import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** The Shorts tab: pages mixed from Home, followed channels' Shorts tabs and searches for history topics. */
final class ShortsFeed {
	private static final String TAG = "ShortsFeed";
	private static final int CHANNELS_PER_PAGE = 4;
	private static final int QUERIES_PER_PAGE = 2;
	private static final int PER_CHANNEL = 6;
	private static final long WAIT_MS = 10_000L;

	private ShortsFeed() {
	}

	/**
	 * @param continuation previous page's {@code next}, or null for the first
	 * @param taste        history picks, used for the first page's searches
	 */
	@NonNull
	static FeedPage page(@Nullable Object continuation, @NonNull FeedClient.Taste taste,
	                     @NonNull List<String> generalQueries, boolean signedIn) {
		return page(continuation instanceof ShortsCursor cursor ? cursor : first(taste, generalQueries), signedIn);
	}

	/**
	 * Where the next Shorts page comes from.
	 * @param homeToken Home continuation; null with {@code homeDone} false means the first page
	 * @param channels  followed channels whose Shorts weren't read yet
	 * @param queries   searches not done yet
	 */
	private record ShortsCursor(@Nullable String homeToken, boolean homeDone,
	                            @NonNull List<String> channels, @NonNull List<String> queries) {
		boolean exhausted() {
			return homeDone && channels.isEmpty() && queries.isEmpty();
		}
	}

	@NonNull
	private static FeedPage page(@NonNull ShortsCursor cursor, boolean signedIn) {
		List<String> channels = cursor.channels().subList(0, Math.min(cursor.channels().size(), CHANNELS_PER_PAGE));
		List<String> queries = cursor.queries().subList(0, Math.min(cursor.queries().size(), QUERIES_PER_PAGE));
		Future<FeedPage> home = cursor.homeDone() ? null : FEED_POOL.submit(() -> homeShorts(cursor.homeToken()));
		List<Future<List<FeedItem>>> sources = new ArrayList<>();
		for (String channelId : channels) sources.add(FEED_POOL.submit(() -> channelShorts(channelId)));
		for (String query : queries) sources.add(FEED_POOL.submit(() -> searchShorts(query)));

		long deadline = System.currentTimeMillis() + WAIT_MS;
		List<List<FeedItem>> lists = new ArrayList<>();
		String homeToken = null;
		if (home != null) {
			try {
				FeedPage page = home.get(Math.max(1L, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
				lists.add(onlyShorts(page.items()));
				if (page.next() instanceof String token) homeToken = token;
			} catch (InterruptedException | ExecutionException | TimeoutException e) {
				Log.w(TAG, "home shorts failed", e);
			}
		}
		for (Future<List<FeedItem>> source : sources) {
			try {
				lists.add(source.get(Math.max(1L, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS));
			} catch (InterruptedException | ExecutionException | TimeoutException e) {
				Log.w(TAG, "shorts source failed", e);
			}
		}
		ShortsCursor next = new ShortsCursor(homeToken, homeToken == null,
						new ArrayList<>(cursor.channels().subList(channels.size(), cursor.channels().size())),
						new ArrayList<>(cursor.queries().subList(queries.size(), cursor.queries().size())));
		return new FeedPage(interleave(lists), next.exhausted() ? null : next, signedIn);
	}

	@NonNull
	private static FeedPage homeShorts(@Nullable String token) throws IOException, ExtractionException {
		FeedPage page = browsePage(Feed.HOME, token, null, new FeedWalker(true));
		if (token == null && page.items().isEmpty()) {
			// signed out Home can be empty without visitor data, retry with it
			String visitor = visitorData();
			if (visitor != null) page = browsePage(Feed.HOME, null, visitor, new FeedWalker(true));
		}
		return page;
	}

	/** Round robin so no single source fills the screen. */
	@NonNull
	private static List<FeedItem> interleave(@NonNull List<List<FeedItem>> lists) {
		List<FeedItem> out = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		for (int index = 0; ; index++) {
			boolean any = false;
			for (List<FeedItem> list : lists) {
				if (index >= list.size()) continue;
				any = true;
				FeedItem item = list.get(index);
				if (item.videoId() != null && seen.add(item.videoId())) out.add(item);
			}
			if (!any) return out;
		}
	}

	@NonNull
	private static List<FeedItem> onlyShorts(@NonNull List<FeedItem> items) {
		List<FeedItem> out = new ArrayList<>();
		for (FeedItem item : items) {
			if (item.shortForm() && item.videoId() != null) out.add(item);
		}
		return out;
	}

	@NonNull
	private static List<FeedItem> channelShorts(@NonNull String channelId) throws IOException, ExtractionException {
		ChannelInfo info = ChannelInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/channel/" + channelId);
		AvatarCache.get().remember("https://www.youtube.com/channel/" + channelId, avatar(info.getAvatars()));
		for (ListLinkHandler tab : info.getTabs()) {
			if (!tab.getContentFilters().contains(ChannelTabs.SHORTS)) continue;
			List<FeedItem> out = new ArrayList<>();
			for (InfoItem item : ChannelTabInfo.getInfo(ServiceList.YouTube, tab).getRelatedItems()) {
				FeedItem converted = convert(item, true);
				if (converted != null && converted.shortForm()) out.add(converted);
				if (out.size() >= PER_CHANNEL) break;
			}
			return out;
		}
		return List.of();
	}

	/** Search results come with Shorts shelves; "#shorts" makes sure there are some. */
	@NonNull
	private static List<FeedItem> searchShorts(@NonNull String query) throws IOException, ExtractionException {
		Localization localization = NewPipe.getPreferredLocalization();
		ContentCountry country = NewPipe.getPreferredContentCountry();
		byte[] body = JsonWriter.string(YoutubeParsingHelper.prepareDesktopJsonBuilder(localization, country)
						.value("query", query + " #shorts").done()).getBytes(StandardCharsets.UTF_8);
		JsonObject response = YoutubeParsingHelper.getJsonPostResponse("search", body, localization);
		FeedWalker parser = new FeedWalker(true);
		parser.walk(response, 0);
		return onlyShorts(parser.items);
	}

	@NonNull
	private static ShortsCursor first(@NonNull FeedClient.Taste current, @NonNull List<String> generalQueries) {
		List<String> channels = new ArrayList<>();
		for (LocalSubscriptions.Channel channel : LocalSubscriptions.get().all()) channels.add(channel.id());
		Collections.shuffle(channels);
		List<String> queries = new ArrayList<>();
		for (String title : current.titles()) queries.add(firstWords(title, 4));
		List<String> general = new ArrayList<>(generalQueries);
		Collections.shuffle(general);
		queries.addAll(general);
		return new ShortsCursor(null, false, channels, queries);
	}
}
