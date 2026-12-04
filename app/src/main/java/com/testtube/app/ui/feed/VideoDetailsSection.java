package com.testtube.app.ui.feed;

import android.content.Context;
import android.text.format.DateUtils;
import android.text.method.LinkMovementMethod;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.testtube.app.R;
import com.testtube.app.extractor.FeedClient;
import com.testtube.app.extractor.LocalSubscriptions;
import com.testtube.app.extractor.VideoDetails;
import com.testtube.app.util.ImageUtils;
import com.testtube.app.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/** Title, numbers, channel, follow button, description and the label above the suggestions. */
final class VideoDetailsSection {
	private static final int COLLAPSED_LINES = 3;

	@NonNull
	private final NativeBrowser.Host host;
	@NonNull
	private final HeaderAdapter adapter = new HeaderAdapter();
	@Nullable
	private VideoDetails details;
	/** What the suggestions are; "Up next" when null or blank. */
	@Nullable
	private String upNext;
	private boolean expanded;

	VideoDetailsSection(@NonNull NativeBrowser.Host host) {
		this.host = host;
	}

	/** The one-row adapter that sits above the suggestions. */
	@NonNull
	RecyclerView.Adapter<?> adapter() {
		return adapter;
	}

	/** Another video: nothing known yet, description collapsed. */
	void clear() {
		details = null;
		expanded = false;
		refresh();
	}

	void setDetails(@NonNull VideoDetails details) {
		this.details = details;
		refresh();
	}

	void setUpNext(@Nullable String label) {
		upNext = label;
		refresh();
	}

	/** Rebinds, e.g. after the channel got followed elsewhere. */
	void refresh() {
		adapter.notifyItemChanged(0);
	}

	private final class HeaderAdapter extends RecyclerView.Adapter<HeaderHolder> {
		@Override
		public int getItemCount() {
			return 1;
		}

		@NonNull
		@Override
		public HeaderHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
			return new HeaderHolder(LayoutInflater.from(parent.getContext())
							.inflate(R.layout.item_watch_header, parent, false));
		}

		@Override
		public void onBindViewHolder(@NonNull HeaderHolder holder, int position) {
			holder.bind();
		}
	}

	private final class HeaderHolder extends RecyclerView.ViewHolder {
		@NonNull
		private final TextView title;
		@NonNull
		private final TextView meta;
		@NonNull
		private final View channel;
		@NonNull
		private final ImageView avatar;
		@NonNull
		private final TextView author;
		@NonNull
		private final TextView votes;
		@NonNull
		private final TextView follow;
		@NonNull
		private final TextView description;
		@NonNull
		private final TextView sectionView;

		HeaderHolder(@NonNull View itemView) {
			super(itemView);
			title = itemView.findViewById(R.id.watch_title);
			meta = itemView.findViewById(R.id.watch_meta);
			channel = itemView.findViewById(R.id.watch_channel);
			avatar = itemView.findViewById(R.id.watch_avatar);
			author = itemView.findViewById(R.id.watch_author);
			votes = itemView.findViewById(R.id.watch_votes);
			follow = itemView.findViewById(R.id.watch_follow);
			description = itemView.findViewById(R.id.watch_description);
			sectionView = itemView.findViewById(R.id.watch_section);
			description.setOnClickListener(v -> {
				expanded = !expanded;
				applyExpanded();
			});
		}

		void bind() {
			Context context = itemView.getContext();
			VideoDetails d = details;
			title.setText(d != null && d.getTitle() != null ? d.getTitle() : "");
			List<String> parts = new ArrayList<>(2);
			if (d != null && d.getViewCount() >= 0) parts.add(context.getString(R.string.feed_views, StringUtils.compactCount(d.getViewCount())));
			if (d != null && d.getUploadDate() != null) {
				parts.add(DateUtils.getRelativeTimeSpanString(d.getUploadDate().getTime(),
								System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS).toString());
			}
			meta.setText(String.join(StringUtils.META_SEPARATOR, parts));
			author.setText(d != null && d.getAuthor() != null ? d.getAuthor() : "");
			votes.setText(d != null && d.getLikeCount() > 0
							? context.getString(R.string.watch_likes, StringUtils.compactCount(d.getLikeCount())) : "");
			String avatarUrl = d != null ? d.getUploaderAvatarUrl() : null;
			if (avatarUrl != null && !avatarUrl.isBlank()) {
				ImageUtils.load(avatar, avatarUrl, R.drawable.bg_avatar_placeholder);
			} else {
				ImageUtils.clear(avatar);
				avatar.setImageDrawable(null);
			}
			String channelUrl = d != null ? FeedClient.mobile(d.getUploaderUrl()) : null;
			channel.setOnClickListener(channelUrl != null ? v -> host.openPage(channelUrl) : null);
			channel.setClickable(channelUrl != null);
			FollowButton.bind(follow, d != null ? LocalSubscriptions.channelIdOf(d.getUploaderUrl()) : null,
							d != null ? d.getAuthor() : null, host::onFollowChanged);
			boolean hasText = DescriptionText.apply(description, d != null ? d.getDescription() : null);
			description.setVisibility(hasText ? View.VISIBLE : View.GONE);
			applyExpanded();
			String label = upNext;
			sectionView.setText(label != null && !label.isBlank() ? label : context.getString(R.string.watch_up_next));
		}

		private void applyExpanded() {
			description.setMaxLines(expanded ? Integer.MAX_VALUE : COLLAPSED_LINES);
			// collapsed: a tap expands instead of opening a link
			description.setMovementMethod(expanded ? LinkMovementMethod.getInstance() : null);
			description.setClickable(true);
		}
	}
}
