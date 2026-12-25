package com.testtube.app.ui.feed;

import android.os.Handler;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.util.UnstableApi;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.testtube.app.Constant;
import com.testtube.app.R;
import com.testtube.app.extractor.FeedClient;
import com.testtube.app.extractor.FeedItem;
import com.testtube.app.extractor.RelatedVideo;
import com.testtube.app.extractor.VideoDetails;
import com.testtube.app.extractor.YoutubeExtractor;
import com.testtube.app.filter.ContentFilters;
import com.testtube.app.nav.TabManager;
import com.testtube.app.ui.queue.QueueSwipe;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

@UnstableApi
final class SuggestionsSection {
	private static final int SEEDS = 4;
	private static final int MAX_EMPTY_PAGES = 3;
	@NonNull
	private final Handler handler;
	@NonNull
	private final YoutubeExtractor extractor;
	@NonNull
	private final FeedClient feedClient;
	@NonNull
	private final TabManager tabManager;
	@NonNull
	private final ContentFilters filters;
	@NonNull
	private final VideoDetailsSection header;
	@NonNull
	private final Predicate<String> seen;
	@NonNull
	private final RecyclerView list;
	@NonNull
	private final FeedAdapter items;
	@NonNull
	private final List<FeedItem> shown = new ArrayList<>();
	@NonNull
	private final Set<String> shownIds = new HashSet<>();
	@Nullable
	private String section;
	@Nullable
	private String note;
	@Nullable
	private String searchedFor;
	@Nullable
	private String videoId;
	@Nullable
	private String continuation;
	private boolean askedForMore;
	private int seedFrom;
	private int emptyPages;
	private boolean suggestions;
	private boolean queueNext;
	@NonNull
	private List<String> queue = List.of();
	private long token;
	private boolean endless;
	private boolean moreLoading;

	SuggestionsSection(@NonNull RecyclerView list,
	                   @NonNull Handler handler,
	                   @NonNull YoutubeExtractor extractor,
	                   @NonNull FeedClient feedClient,
	                   @NonNull TabManager tabManager,
	                   @NonNull ContentFilters filters,
	                   @NonNull NativeBrowser.Host host,
	                   @NonNull VideoDetailsSection header,
	                   @NonNull Predicate<String> seen) {
		this.list = list;
		this.handler = handler;
		this.extractor = extractor;
		this.feedClient = feedClient;
		this.tabManager = tabManager;
		this.filters = filters;
		this.header = header;
		this.seen = seen;
		items = new FeedAdapter(filters, new FeedAdapter.HostActions(host));
		items.setShowAvatars(true);
		LinearLayoutManager layout = new LinearLayoutManager(list.getContext());
		list.setLayoutManager(layout);
		list.addOnScrollListener(new RecyclerView.OnScrollListener() {
			@Override
			public void onScrolled(@NonNull RecyclerView view, int dx, int dy) {
				if (dy > 0 && endless && layout.findLastVisibleItemPosition() >= layout.getItemCount() - 6) {
					loadMore();
				}
			}
		});
		new ItemTouchHelper(new QueueSwipe(list.getContext(), new QueueSwipe.Target() {
			@Nullable
			@Override
			public FeedItem itemFor(@NonNull RecyclerView.ViewHolder holder) {
				return items.itemAt(holder);
			}

			@Override
			public void enqueue(@NonNull FeedItem item) {
				host.enqueue(item);
			}

			@Override
			public void follow(@NonNull FeedItem item) {
				host.follow(item);
			}
		})).attachToRecyclerView(list);
		list.setItemViewCacheSize(4);
	}

	@NonNull
	RecyclerView.Adapter<?> adapter() {
		return items;
	}

	void refreshStates() {
		List<FeedItem> kept = visible(shown);
		if (kept.size() == shown.size()) {
			items.refreshStates();
			return;
		}
		shown.clear();
		shown.addAll(kept);
		shownIds.clear();
		for (FeedItem item : kept) {
			if (item.videoId() != null) shownIds.add(item.videoId());
		}
		if (suggestions) putNextFirst();
		items.submit(new ArrayList<>(shown));
		publish();
	}

	void clear() {
		token++;
		section = null;
		note = null;
		searchedFor = null;
		set(new ArrayList<>(), false, false);
	}

	void setVideo(@Nullable String videoId) {
		if (Objects.equals(this.videoId, videoId)) return;
		this.videoId = videoId;
		updateQueueNext();
	}

	void setQueue(@NonNull List<String> videoIds) {
		queue = List.copyOf(videoIds);
		updateQueueNext();
	}

	void load(@NonNull String videoId, boolean playlist) {
		long current = ++token;
		note = null;
		updateLabel();
		if (!playlist) {
			loadRelated(current, videoId);
			return;
		}
		tabManager.loadPlaylist(result -> {
			if (current != token) return;
			if (result != null && !result.items().isEmpty()) {
				section = result.title();
				set(visible(result.items()), false, false);
			} else {
				loadRelated(current, videoId);
			}
		});
	}

	void searchFor(@NonNull VideoDetails details) {
		if (details.getId().equals(searchedFor)) return;
		searchedFor = details.getId();
		String query = details.getTitle() != null && !details.getTitle().isBlank()
						? details.getTitle() : details.getAuthor();
		if (query != null && !query.isBlank()) show(++token, feedClient.search(query, null));
	}

	private void loadRelated(long current, @NonNull String videoId) {
		section = null;
		updateLabel();
		feedClient.related(videoId).result.whenComplete((page, error) -> handler.post(() -> {
			if (current != token) return;
			List<FeedItem> out = page != null ? visible(page.items()) : List.of();
			if (out.isEmpty()) {
				loadExtractorRelated(current, videoId);
				return;
			}
			set(out, true, true);
			continuation = page.next() instanceof String more ? more : null;
			askedForMore = true;
		}));
	}

	private void loadExtractorRelated(long current, @NonNull String videoId) {
		extractor.getRelatedVideos(videoId).whenComplete((related, error) -> handler.post(() -> {
			if (current != token) return;
			List<FeedItem> out = new ArrayList<>();
			if (related != null) {
				for (RelatedVideo video : related) {
					if (video.title() == null) continue;
					out.add(new FeedItem(FeedItem.Kind.VIDEO, Constant.HOME_URL + "/watch?v=" + video.id(), video.id(),
									video.title(), video.uploaderName(), FeedClient.mobile(video.uploaderUrl()),
									FeedItem.thumbnailFor(video.id()), video.durationSeconds(),
									video.viewCount(), video.published(), false, false, video.uploaderAvatarUrl()));
				}
			}
			note = out.isEmpty() ? list.getContext().getString(R.string.watch_no_suggestions) : null;
			set(out, true, true);
		}));
	}

	private void show(long current, @NonNull FeedClient.Call call) {
		call.result.whenComplete((page, error) -> handler.post(() -> {
			if (current != token) return;
			List<FeedItem> out = page != null ? visible(page.items()) : new ArrayList<>();
			note = out.isEmpty() ? list.getContext().getString(R.string.watch_no_suggestions) : null;
			set(out, false, true);
		}));
	}

	private void loadMore() {
		String id = videoId;
		if (moreLoading || shown.isEmpty() || id == null) return;
		long current = token;
		boolean firstPage = !askedForMore;
		String next = continuation;
		FeedClient.Call call;
		if (next != null) {
			call = feedClient.moreRelated(id, next);
		} else if (firstPage) {
			askedForMore = true;
			call = feedClient.related(id);
		} else {
			List<String> seeds = nextSeeds();
			if (seeds.isEmpty()) return;
			call = feedClient.relatedOf(seeds, new HashSet<>(shownIds));
		}
		moreLoading = true;
		call.result.whenComplete((page, error) -> handler.post(() -> {
			if (current != token) return;
			moreLoading = false;
			if (page == null) return;
			continuation = page.next() instanceof String more ? more : null;
			boolean added = false;
			for (FeedItem item : visible(page.items())) {
				if (item.videoId() != null && shownIds.add(item.videoId())) {
					shown.add(item);
					added = true;
				}
			}
			if (added) {
				emptyPages = 0;
				items.submit(new ArrayList<>(shown));
				publish();
			} else if ((continuation != null || firstPage) && ++emptyPages <= MAX_EMPTY_PAGES) {
				loadMore();
			}
		}));
	}

	@NonNull
	private List<String> nextSeeds() {
		List<String> ids = new ArrayList<>(SEEDS);
		while (seedFrom < shown.size() && ids.size() < SEEDS) {
			String id = shown.get(seedFrom++).videoId();
			if (id != null) ids.add(id);
		}
		return ids;
	}

	private void set(@NonNull List<FeedItem> source, boolean grows, boolean suggestions) {
		shown.clear();
		shownIds.clear();
		for (FeedItem item : source) {
			shown.add(item);
			if (item.videoId() != null) shownIds.add(item.videoId());
		}
		this.suggestions = suggestions;
		continuation = null;
		askedForMore = false;
		seedFrom = 0;
		emptyPages = 0;
		if (suggestions) putNextFirst();
		endless = grows;
		moreLoading = false;
		items.submit(new ArrayList<>(shown));
		publish();
		updateLabel();
	}

	private void putNextFirst() {
		for (int i = 0; i < shown.size(); i++) {
			String id = shown.get(i).videoId();
			if (id == null || id.equals(videoId) || seen.test(id)) continue;
			if (i > 0) shown.add(0, shown.remove(i));
			return;
		}
	}

	private void publish() {
		tabManager.setUpNext(videoId, suggestions ? shown : List.of());
	}

	private void updateQueueNext() {
		int index = videoId == null ? -1 : queue.indexOf(videoId);
		boolean next = index < 0 ? !queue.isEmpty() : index < queue.size() - 1;
		if (next == queueNext) return;
		queueNext = next;
		updateLabel();
	}

	private void updateLabel() {
		String label = note != null ? note : section;
		if (label == null && queueNext) label = list.getContext().getString(R.string.watch_suggestions);
		header.setUpNext(label);
	}

	@NonNull
	private List<FeedItem> visible(@NonNull List<FeedItem> source) {
		return filters.visible(source, ContentFilters.Scope.EVERYWHERE);
	}
}
