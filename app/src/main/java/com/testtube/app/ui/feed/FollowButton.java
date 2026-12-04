package com.testtube.app.ui.feed;

import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.testtube.app.R;
import com.testtube.app.extractor.LocalSubscriptions;
import com.testtube.app.util.ToastUtils;

/** Follow / Following under a video (watch screen, Shorts). Follows without an account. */
final class FollowButton {
	private FollowButton() {
	}

	/** Hidden when the channel isn't known. {@code onChanged} runs after every tap. */
	static void bind(@NonNull TextView follow, @Nullable String channelId, @Nullable String name,
	                 @NonNull Runnable onChanged) {
		if (channelId == null) {
			follow.setVisibility(View.GONE);
			follow.setOnClickListener(null);
			return;
		}
		LocalSubscriptions subscriptions = LocalSubscriptions.get();
		follow.setVisibility(View.VISIBLE);
		showState(follow, subscriptions.isFollowing(channelId));
		follow.setOnClickListener(v -> {
			if (subscriptions.isFollowing(channelId)) {
				subscriptions.remove(channelId);
			} else {
				subscriptions.add(new LocalSubscriptions.Channel(channelId, name != null ? name : ""));
				ToastUtils.show(v.getContext(), R.string.subs_followed);
			}
			showState(follow, subscriptions.isFollowing(channelId));
			onChanged.run();
		});
	}

	private static void showState(@NonNull TextView follow, boolean following) {
		follow.setText(following ? R.string.watch_following : R.string.watch_follow);
	}
}
