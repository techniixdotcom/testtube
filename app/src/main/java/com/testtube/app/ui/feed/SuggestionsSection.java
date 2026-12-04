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
import java.util.Set;

/** The list under the header: the open playlist, or suggestions that keep loading as you scroll. */
@UnstableApi
final class SuggestionsSection {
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
	                   @NonNull VideoDetailsSection header) {
		this.list = list;
		this.handler = handler;
		this.extractor = extractor;
		this.feedClient = feedClient;
		this.tabManager = tabManager;
		this.filters = filters;
		this.header = header;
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
		updateLabel();
		set(new ArrayList<>(), false);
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
				updateLabel();
				set(visible(result.items()), false);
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
		if (query != null && !query.isBlank()) show(++token, feedClient.search(query, null), false);
	}

	private void loadRelated(long current, @NonNull String videoId) {
		section = null;
		updateLabel();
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
			if (!out.isEmpty()) {
				set(out, true);
				return;
			}
			// the extractor had none: YouTube's "next"
			show(current, feedClient.related(videoId), true);
		}));
	}

	/** Shows what {@code call} brings, unless something newer was asked for meanwhile. */
	private void show(long current, @NonNull FeedClient.Call call, boolean grows) {
		call.result.whenComplete((page, error) -> handler.post(() -> {
			if (current != token) return;
			List<FeedItem> out = page != null ? visible(page.items()) : new ArrayList<>();
			note = out.isEmpty() ? list.getContext().getString(R.string.watch_no_suggestions) : null;
			updateLabel();
			set(out, grows);
		}));
	}

	private void loadMore() {
		if (moreLoading || shown.isEmpty()) return;
		moreLoading = true;
		long current = token;
		FeedClient.Call call = feedClient.moreRelated(new ArrayList<>(shownIds), new HashSet<>(shownIds));
		call.result.whenComplete((page, error) -> handler.post(() -> {
			if (current != token) return;
			moreLoading = false;
			if (page == null) return;
			boolean added = false;
			for (FeedItem item : visible(page.items())) {
				if (item.videoId() != null && shownIds.add(item.videoId())) {
					shown.add(item);
					added = true;
				}
			}
			if (added) items.submit(new ArrayList<>(shown));
		}));
	}

	private void set(@NonNull List<FeedItem> source, boolean grows) {
		shown.clear();
		shownIds.clear();
		for (FeedItem item : source) {
			shown.add(item);
			if (item.videoId() != null) shownIds.add(item.videoId());
		}
		endless = grows;
		moreLoading = false;
		items.submit(new ArrayList<>(shown));
	}

	private void updateLabel() {
		header.setUpNext(note != null ? note : section);
	}

	@NonNull
	private List<FeedItem> visible(@NonNull List<FeedItem> source) {
		return filters.visible(source, ContentFilters.Scope.EVERYWHERE);
	}
}
