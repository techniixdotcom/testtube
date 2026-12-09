package com.testtube.app.ui.feed;

import android.os.Handler;
import android.os.Looper;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.util.UnstableApi;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.tabs.TabLayout;
import com.testtube.app.R;
import com.testtube.app.external.ExternalIds;
import com.testtube.app.extractor.AvatarCache;
import com.testtube.app.extractor.CommentClient;
import com.testtube.app.extractor.FeedClient;
import com.testtube.app.extractor.VideoDetails;
import com.testtube.app.extractor.YoutubeExtractor;
import com.testtube.app.filter.ContentFilters;
import com.testtube.app.nav.TabManager;
import com.testtube.app.player.common.PlayerPreferences;
import com.testtube.app.util.UrlUtils;

import java.util.List;
import java.util.Objects;

@UnstableApi
public final class WatchPanel {
	@NonNull
	private final RecyclerView list;
	@NonNull
	private final View chatPanel;
	@NonNull
	private final TabLayout tabs;
	@NonNull
	private final VideoDetailsSection header;
	@NonNull
	private final SuggestionsSection suggestions;
	@NonNull
	private final CommentsSection comments;
	@NonNull
	private final LiveChatSection chat;
	@Nullable
	private String url;
	@Nullable
	private String videoId;
	private boolean live;
	private boolean external;
	private boolean chatTab;
	private boolean onScreen;

	public WatchPanel(@NonNull View root,
	                  @NonNull YoutubeExtractor extractor,
	                  @NonNull FeedClient feedClient,
	                  @NonNull CommentClient commentClient,
	                  @NonNull TabManager tabManager,
	                  @NonNull ContentFilters filters,
	                  @NonNull PlayerPreferences prefs,
	                  @NonNull NativeBrowser.Host host) {
		Handler handler = new Handler(Looper.getMainLooper());
		list = root.findViewById(R.id.watch_list);
		chatPanel = root.findViewById(R.id.watch_chat);
		tabs = root.findViewById(R.id.watch_tabs);
		header = new VideoDetailsSection(host);
		suggestions = new SuggestionsSection(list, handler, extractor, feedClient, tabManager, filters, host, header,
						id -> filters.isWatched(id) || prefs.wasRecentlyPlayed(id));
		list.setAdapter(new ConcatAdapter(header.adapter(), suggestions.adapter()));
		comments = new CommentsSection(root, handler, commentClient, tabManager);
		chat = new LiveChatSection(root);
		tabs.addTab(tabs.newTab().setText(R.string.watch_tab_description));
		tabs.addTab(tabs.newTab().setText(R.string.watch_tab_comments));
		tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
			@Override
			public void onTabSelected(TabLayout.Tab tab) {
				chatTab = tab.getPosition() == 1;
				applyTab();
			}

			@Override
			public void onTabUnselected(TabLayout.Tab tab) {
			}

			@Override
			public void onTabReselected(TabLayout.Tab tab) {
			}
		});
	}

	public void show(@Nullable String url) {
		if (Objects.equals(this.url, url)) return;
		String id = ExternalIds.idOf(url);
		boolean sameVideo = id != null && id.equals(videoId);
		String previousList = this.url != null ? UrlUtils.getQueryParameter(this.url, "list") : null;
		String playlist = url != null ? UrlUtils.getQueryParameter(url, "list") : null;
		boolean listChanged = !Objects.equals(previousList, playlist);
		this.url = url;
		if (!sameVideo) {
			videoId = id;
			header.clear();
			suggestions.setVideo(id);
		}
		if (url == null || id == null) {
			suggestions.clear();
			chat.release();
			return;
		}
		if (!sameVideo) {
			live = false;
			chat.invalidate();
			comments.reset(id, false);
			applyExternal(ExternalIds.isExternal(id));
			if (external) suggestions.clear();
			applyTab();
		}
		if (!external && (!sameVideo || listChanged)) {
			if (listChanged) suggestions.clear();
			suggestions.load(id, playlist != null);
		}
		list.scrollToPosition(0);
	}

	public void onDetails(@NonNull VideoDetails details) {
		String id = videoId;
		if (id == null || !id.equals(details.getId())) return;
		if (live != details.isLive()) {
			live = details.isLive();
			chat.invalidate();
			comments.reset(id, live);
			applyTab();
		}
		Long seconds = details.getDuration();
		comments.setDurationMs(live || seconds == null ? 0L : Math.max(0L, seconds) * 1000L);
		if (external) suggestions.searchFor(details);
		AvatarCache.get().remember(details.getUploaderUrl(), details.getUploaderAvatarUrl());
		header.setDetails(details);
	}

	public void onFiltersChanged() {
		suggestions.refreshStates();
	}

	public void setQueue(@NonNull List<String> videoIds) {
		suggestions.setQueue(videoIds);
	}

	public void onFollowChanged() {
		header.refresh();
	}

	public void refreshCommentBox() {
		comments.refreshBox();
	}

	public void setOnScreen(boolean onScreen) {
		if (this.onScreen == onScreen) return;
		this.onScreen = onScreen;
		syncChat();
	}

	public void release() {
		chat.release();
	}

	private void applyExternal(boolean isExternal) {
		external = isExternal;
		tabs.setVisibility(isExternal ? View.GONE : View.VISIBLE);
		if (isExternal && chatTab) {
			chatTab = false;
			TabLayout.Tab first = tabs.getTabAt(0);
			if (first != null) first.select();
		}
	}

	private void applyTab() {
		TabLayout.Tab second = tabs.getTabAt(1);
		if (second != null) second.setText(live ? R.string.watch_tab_chat : R.string.watch_tab_comments);
		list.setVisibility(chatTab ? View.GONE : View.VISIBLE);
		chatPanel.setVisibility(chatTab ? View.VISIBLE : View.GONE);
		chat.setVisible(live);
		comments.setVisible(!live);
		syncChat();
		if (chatTab && !live) comments.loadFirst();
	}

	private void syncChat() {
		chat.show(onScreen && chatTab && live ? videoId : null);
	}
}
