package com.testtube.app.ui.feed;

import android.content.Context;
import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.util.UnstableApi;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.textfield.TextInputLayout;
import com.testtube.app.AppSettings;
import com.testtube.app.R;
import com.testtube.app.external.ExternalIds;
import com.testtube.app.extractor.CommentClient;
import com.testtube.app.nav.TabManager;
import com.testtube.app.util.ToastUtils;

import org.schabi.newpipe.extractor.Page;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

@UnstableApi
final class CommentsSection {
	@NonNull
	private final Handler handler;
	@NonNull
	private final CommentClient client;
	@NonNull
	private final RecyclerView list;
	@NonNull
	private final TextView message;
	@NonNull
	private final CommentAdapter comments;
	@NonNull
	private final View box;
	@NonNull
	private final EditText input;
	@NonNull
	private final ImageButton send;
	@NonNull
	private final View replyBar;
	@NonNull
	private final TextView replyTo;
	@NonNull
	private final TextInputLayout inputLayout;
	@Nullable
	private String videoId;
	private boolean live;
	@Nullable
	private String loadedFor;
	@Nullable
	private Page next;
	private boolean loading;
	private long token;
	@Nullable
	private String createParams;
	private boolean posting;
	@Nullable
	private CommentAdapter.Entry replyEntry;
	@Nullable
	private CommentAdapter.CommentThread replyThread;

	CommentsSection(@NonNull View root,
	                @NonNull Handler handler,
	                @NonNull CommentClient client,
	                @NonNull TabManager tabManager) {
		this.handler = handler;
		this.client = client;
		message = root.findViewById(R.id.watch_comments_message);
		list = root.findViewById(R.id.watch_comments);
		box = root.findViewById(R.id.watch_comment_box);
		input = root.findViewById(R.id.watch_comment_input);
		send = root.findViewById(R.id.watch_comment_send);
		inputLayout = root.findViewById(R.id.watch_comment_layout);
		replyBar = root.findViewById(R.id.watch_reply_bar);
		replyTo = root.findViewById(R.id.watch_reply_to);
		root.findViewById(R.id.watch_reply_cancel).setOnClickListener(v -> cancelReply());
		comments = new CommentAdapter(new CommentAdapter.Listener() {
			@Override
			public void onToggleReplies(@NonNull CommentAdapter.CommentThread thread) {
				toggleReplies(thread);
			}

			@Override
			public void onMoreReplies(@NonNull CommentAdapter.CommentThread thread) {
				if (!thread.loading && thread.next != null) loadReplies(thread, thread.next);
			}

			@Override
			public void onLike(@NonNull CommentAdapter.Entry entry) {
				like(entry);
			}

			@Override
			public void onReply(@NonNull CommentAdapter.CommentThread thread, @NonNull CommentAdapter.Entry entry) {
				startReply(thread, entry);
			}

			@Override
			public void onSeek(long positionMs) {
				String id = videoId;
				if (id != null) tabManager.seekWatch(id, positionMs);
			}
		});
		input.addTextChangedListener(new TextWatcher() {
			@Override
			public void beforeTextChanged(CharSequence text, int start, int count, int after) {
			}

			@Override
			public void onTextChanged(CharSequence text, int start, int before, int count) {
			}

			@Override
			public void afterTextChanged(Editable text) {
				updateSendButton();
			}
		});
		send.setOnClickListener(v -> post());
		LinearLayoutManager layout = new LinearLayoutManager(root.getContext());
		list.setLayoutManager(layout);
		list.setHasFixedSize(true);
		list.setAdapter(comments);
		list.addOnScrollListener(new RecyclerView.OnScrollListener() {
			@Override
			public void onScrolled(@NonNull RecyclerView view, int dx, int dy) {
				if (dy > 0 && layout.findLastVisibleItemPosition() >= comments.getItemCount() - 5) {
					load(false);
				}
			}
		});
	}

	void reset(@Nullable String videoId, boolean live) {
		this.videoId = videoId;
		this.live = live;
		token++;
		loadedFor = null;
		next = null;
		loading = false;
		createParams = null;
		replyEntry = null;
		replyThread = null;
		comments.setDurationMs(0L);
		comments.submit(new ArrayList<>());
		message.setVisibility(View.GONE);
		input.setText("");
		refreshBox();
	}

	void setDurationMs(long durationMs) {
		comments.setDurationMs(durationMs);
	}

	void setVisible(boolean visible) {
		list.setVisibility(visible ? View.VISIBLE : View.GONE);
	}

	void loadFirst() {
		load(true);
	}

	void refreshBox() {
		boolean actions = AppSettings.commentingEnabled() && !live && client.isSignedIn();
		comments.setActionsEnabled(actions);
		if (!actions) {
			replyEntry = null;
			replyThread = null;
		}
		boolean replying = replyEntry != null;
		boolean shown = actions && (createParams != null || replying);
		box.setVisibility(shown ? View.VISIBLE : View.GONE);
		replyBar.setVisibility(shown && replying ? View.VISIBLE : View.GONE);
		inputLayout.setHint(replying ? R.string.comment_reply_hint : R.string.comment_hint);
		if (!shown) hideKeyboard();
		updateSendButton();
	}

	private void load(boolean first) {
		String id = videoId;
		if (id == null || live || loading || ExternalIds.isExternal(id)) return;
		if (first && id.equals(loadedFor)) return;
		if (!first && next == null) return;
		loadedFor = id;
		loading = true;
		if (first) message.setVisibility(View.GONE);
		long current = token;
		Page page = first ? null : next;
		client.comments(id, page).whenComplete((result, error) -> handler.post(() -> {
			if (current != token) return;
			loading = false;
			if (error != null || result == null) {
				if (first) {
					loadedFor = null;
					message.setText(R.string.page_tab_error);
					message.setOnClickListener(v -> load(true));
					message.setVisibility(View.VISIBLE);
				}
				return;
			}
			message.setOnClickListener(null);
			next = result.next();
			if (first) {
				createParams = result.createParams();
				refreshBox();
			}
			comments.add(result.items());
			Context context = list.getContext();
			if (result.disabled()) {
				message.setText(context.getString(R.string.watch_comments_disabled));
			} else if (comments.getItemCount() == 0) {
				message.setText(context.getString(R.string.watch_comments_empty));
			}
			message.setVisibility(comments.getItemCount() == 0 && (result.disabled() || result.next() == null)
							? View.VISIBLE : View.GONE);
		}));
	}

	private void toggleReplies(@NonNull CommentAdapter.CommentThread thread) {
		if (!comments.actionsEnabled()) return;
		int oldRows = thread.rowCount();
		thread.expanded = !thread.expanded;
		if (thread.expanded && !thread.loaded && !thread.loading) {
			Page first = thread.top.comment.replies();
			if (first != null) {
				loadReplies(thread, first);
				return;
			}
		}
		comments.threadChanged(thread, oldRows);
	}

	private void loadReplies(@NonNull CommentAdapter.CommentThread thread, @NonNull Page page) {
		String id = loadedFor;
		if (id == null) return;
		int oldRows = thread.rowCount();
		thread.expanded = true;
		thread.loading = true;
		thread.next = null;
		comments.threadChanged(thread, oldRows);
		long current = token;
		Context context = list.getContext();
		client.comments(id, page).whenComplete((result, error) -> handler.post(() -> {
			if (current != token) return;
			int rowsBefore = thread.rowCount();
			thread.loading = false;
			if (error != null || result == null) {
				thread.next = page;
				ToastUtils.show(context, R.string.comment_replies_failed);
			} else {
				thread.loaded = true;
				List<CommentAdapter.Entry> posted = new ArrayList<>();
				thread.replies.removeIf(entry -> entry.local && posted.add(entry));
				for (CommentClient.Comment reply : result.items()) {
					thread.replies.add(new CommentAdapter.Entry(reply, false));
					posted.removeIf(entry -> entry.comment.text().equals(reply.text()));
				}
				thread.replies.addAll(posted);
				thread.next = result.next();
			}
			comments.threadChanged(thread, rowsBefore);
		}));
	}

	private void like(@NonNull CommentAdapter.Entry entry) {
		if (entry.liking || !comments.actionsEnabled()) return;
		String action = entry.liked ? entry.comment.unlikeParams() : entry.comment.likeParams();
		if (action == null) return;
		boolean wasLiked = entry.liked;
		int wasLikes = entry.likes;
		entry.liked = !wasLiked;
		entry.likes = Math.max(0, wasLikes + (wasLiked ? -1 : 1));
		entry.liking = true;
		comments.entryChanged(entry);
		long current = token;
		Context context = list.getContext();
		client.commentAction(action).whenComplete((done, error) -> handler.post(() -> {
			entry.liking = false;
			if (error != null) {
				entry.liked = wasLiked;
				entry.likes = wasLikes;
				ToastUtils.show(context, R.string.comment_like_failed);
			}
			if (current == token) comments.entryChanged(entry);
		}));
	}

	private void startReply(@NonNull CommentAdapter.CommentThread thread, @NonNull CommentAdapter.Entry entry) {
		if (!comments.actionsEnabled() || entry.comment.replyParams() == null) return;
		replyThread = thread;
		replyEntry = entry;
		String author = entry.comment.author();
		Context context = input.getContext();
		replyTo.setText(context.getString(R.string.comment_replying_to,
						author.isBlank() ? context.getString(R.string.comment_you) : author));
		if (entry != thread.top && author.startsWith("@") && input.length() == 0) {
			input.setText(author + " ");
			input.setSelection(input.length());
		}
		refreshBox();
		input.requestFocus();
		InputMethodManager keyboard = context.getSystemService(InputMethodManager.class);
		if (keyboard != null) keyboard.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
	}

	private void cancelReply() {
		replyEntry = null;
		replyThread = null;
		refreshBox();
	}

	private void updateSendButton() {
		Editable text = input.getText();
		send.setEnabled(!posting && text != null && !text.toString().isBlank());
	}

	private void post() {
		Editable typed = input.getText();
		String text = typed == null ? "" : typed.toString().trim();
		if (text.isEmpty() || posting) return;
		CommentAdapter.Entry target = replyEntry;
		CommentAdapter.CommentThread thread = replyThread;
		boolean reply = target != null && thread != null;
		CompletableFuture<CommentClient.Comment> request;
		if (reply) {
			String replyParams = target.comment.replyParams();
			if (replyParams == null) return;
			request = client.postReply(replyParams, text);
		} else {
			String params = createParams;
			if (params == null) return;
			request = client.postComment(params, text);
		}
		posting = true;
		updateSendButton();
		long current = token;
		Context context = input.getContext();
		request.whenComplete((posted, error) -> handler.post(() -> {
			this.posting = false;
			if (error != null || posted == null) {
				ToastUtils.show(context, reply ? R.string.comment_reply_failed : R.string.comment_failed);
				updateSendButton();
				return;
			}
			ToastUtils.show(context, reply ? R.string.comment_reply_posted : R.string.comment_posted);
			if (current != token) return;
			input.setText("");
			hideKeyboard();
			String author = posted.author().isBlank() ? context.getString(R.string.comment_you) : posted.author();
			CommentClient.Comment shown = CommentClient.Comment.posted(author, posted.text(),
							context.getString(R.string.comment_just_now));
			if (reply) {
				if (replyEntry == target) cancelReply();
				addReply(thread, shown);
			} else {
				comments.addFirst(shown);
				list.scrollToPosition(0);
				message.setVisibility(View.GONE);
			}
		}));
	}

	private void addReply(@NonNull CommentAdapter.CommentThread thread, @NonNull CommentClient.Comment reply) {
		if (thread.replyCount >= 0) thread.replyCount++;
		int oldRows = thread.rowCount();
		thread.replies.add(new CommentAdapter.Entry(reply, true));
		thread.expanded = true;
		comments.threadChanged(thread, oldRows);
		Page first = thread.top.comment.replies();
		if (!thread.loaded && !thread.loading && first != null) loadReplies(thread, first);
		int row = comments.firstRow(thread);
		if (row >= 0) list.scrollToPosition(row + thread.replies.size());
	}

	private void hideKeyboard() {
		if (!input.hasFocus()) return;
		InputMethodManager keyboard = input.getContext().getSystemService(InputMethodManager.class);
		if (keyboard != null) keyboard.hideSoftInputFromWindow(input.getWindowToken(), 0);
		input.clearFocus();
	}
}
