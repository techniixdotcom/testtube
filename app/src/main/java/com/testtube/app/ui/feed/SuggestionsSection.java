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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The list under the header: the open playlist, or suggestions that keep loading as you scroll.
 * Suggestions start with what autoplay plays next, and autoplay plays exactly that ({@link
 * TabManager#upNext}).
 */
@UnstableApi
final class SuggestionsSection {
	/** Videos whose suggestions are asked for once YouTube's own list for this one ran out. */
	private static final int SEEDS = 4;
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
	/** Watched or played lately: not put first, so autoplay doesn't go back and forth. */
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
	/** Playlist title, or null for suggestions. */
	@Nullable
	private String section;
	/** Shown instead of the section when there's nothing to suggest. */
	@Nullable
	private String note;
	/** External video whose suggestions were requested, so it's only asked once. */
	@Nullable
	private String searchedFor;
	/** Video whose suggestions or playlist this is. */
	@Nullable
	private String videoId;
	/** Token for more of this video's own suggestions; null once they ran out (or not asked yet). */
	@Nullable
	private String continuation;
	/** YouTube's own list (which has the token) was asked for. */
	private boolean askedForMore;
	/** Suggestions (not a playlist or nothing); only they are what autoplay picks from. */
	private boolean suggestions;
	/** The queue plays next, so the suggestions aren't "Up next". */
	private boolean queueNext;
	/** Video ids in the queue, in order. */
	@NonNull
	private List<String> queue = List.of();
	/** Bumped by every new request; answers for an older one are dropped. */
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
		// avatars next to suggestions, like Home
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

	/** Blocked channels or watched marks changed. */
	void refreshStates() {
		items.refreshStates();
	}

	/** Empties the list and drops whatever was still loading. */
	void clear() {
		token++;
		section = null;
		note = null;
		searchedFor = null;
		set(new ArrayList<>(), false, false);
	}

	/** Another video opened: what's next and the label follow it. */
	void setVideo(@Nullable String videoId) {
		if (Objects.equals(this.videoId, videoId)) return;
		this.videoId = videoId;
		updateQueueNext();
	}

	/** The queue changed; it plays next unless the open video is its last one. */
	void setQueue(@NonNull List<String> videoIds) {
		queue = List.copyOf(videoIds);
		updateQueueNext();
	}

	/**
	 * Loads what comes after {@code videoId}: the open playlist when there is one, otherwise
	 * suggestions. What's shown stays until the answer comes, so a playlist doesn't flicker.
	 */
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

	/** An external video has no YouTube suggestions: a search for its title (or author) instead, once. */
	void searchFor(@NonNull VideoDetails details) {
		if (details.getId().equals(searchedFor)) return;
		searchedFor = details.getId();
		String query = details.getTitle() != null && !details.getTitle().isBlank()
						? details.getTitle() : details.getAuthor();
		if (query != null && !query.isBlank()) show(++token, feedClient.search(query, null));
	}

	/**
	 * YouTube's suggestions for the video, in its order with its own autoplay pick first, and the
	 * token for more; the extractor's copy if that fails.
	 */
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

	/** Shows what {@code call} brings, unless something newer was asked for meanwhile. */
	private void show(long current, @NonNull FeedClient.Call call) {
		call.result.whenComplete((page, error) -> handler.post(() -> {
			if (current != token) return;
			List<FeedItem> out = page != null ? visible(page.items()) : new ArrayList<>();
			note = out.isEmpty() ? list.getContext().getString(R.string.watch_no_suggestions) : null;
			set(out, false, true);
		}));
	}

	/**
	 * More of this video's own suggestions, most related first: YouTube's list for it page by page,
	 * then suggestions of the first few shown.
	 */
	private void loadMore() {
		String id = videoId;
		if (moreLoading || shown.isEmpty() || id == null) return;
		moreLoading = true;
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
			call = feedClient.relatedOf(firstIds(), new HashSet<>(shownIds));
		}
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
				items.submit(new ArrayList<>(shown));
				publish();
			} else if (continuation != null || firstPage) {
				// YouTube's first page repeats what's shown: go on without waiting for another scroll
				loadMore();
			}
		}));
	}

	/** Ids of the first {@link #SEEDS} shown, most related first. */
	@NonNull
	private List<String> firstIds() {
		List<String> ids = new ArrayList<>(SEEDS);
		for (FeedItem item : shown) {
			if (ids.size() >= SEEDS) break;
			if (item.videoId() != null) ids.add(item.videoId());
		}
		return ids;
	}

	/** @param suggestions suggestions autoplay picks from, not a playlist */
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
		if (suggestions) putNextFirst();
		endless = grows;
		moreLoading = false;
		items.submit(new ArrayList<>(shown));
		publish();
		updateLabel();
	}

	/**
	 * Moves what autoplay plays to the top: the most related suggestion not watched or played
	 * lately. With none, the order stays and autoplay looks elsewhere.
	 */
	private void putNextFirst() {
		for (int i = 0; i < shown.size(); i++) {
			String id = shown.get(i).videoId();
			if (id == null || id.equals(videoId) || seen.test(id)) continue;
			if (i > 0) shown.add(0, shown.remove(i));
			return;
		}
	}

	/** Tells autoplay what's shown, so it plays the first. Nothing for a playlist. */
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
