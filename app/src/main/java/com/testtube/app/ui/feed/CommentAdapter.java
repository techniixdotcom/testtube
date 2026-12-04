package com.testtube.app.ui.feed;

import android.content.Context;
import android.content.res.ColorStateList;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.TextViewCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.testtube.app.R;
import com.testtube.app.extractor.CommentClient;
import com.testtube.app.util.StringUtils;
import com.testtube.app.util.ViewUtils;

import org.schabi.newpipe.extractor.Page;

import java.util.ArrayList;
import java.util.List;

/**
 * Comments, each followed by its replies when opened (oldest first, like YouTube) and a row to
 * load more of them. Like, reply and replies only show when {@link #setActionsEnabled} says the
 * account may use them.
 */
final class CommentAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
	interface Listener {
		void onToggleReplies(@NonNull CommentThread thread);

		void onMoreReplies(@NonNull CommentThread thread);

		void onLike(@NonNull Entry entry);

		void onReply(@NonNull CommentThread thread, @NonNull Entry entry);

		/** A time in a comment was tapped. */
		void onSeek(long positionMs);
	}

	/** A comment or reply, with the like as it is now here. */
	static final class Entry {
		@NonNull
		final CommentClient.Comment comment;
		boolean liked;
		int likes;
		/** A like or unlike is on its way. */
		boolean liking;
		/** Posted here; replaced by YouTube's copy once that loads. */
		final boolean local;

		Entry(@NonNull CommentClient.Comment comment, boolean local) {
			this.comment = comment;
			this.local = local;
			liked = comment.liked();
			likes = Math.max(0, comment.likes());
		}

		/** Both directions are needed, the button flips between them. */
		boolean likeable() {
			return comment.likeParams() != null && comment.unlikeParams() != null;
		}
	}

	/** A top-level comment and what's been loaded of its replies. */
	static final class CommentThread {
		@NonNull
		final Entry top;
		@NonNull
		final List<Entry> replies = new ArrayList<>();
		/** -1 if YouTube didn't say. */
		int replyCount;
		boolean expanded;
		boolean loading;
		/** The first page was asked for (or there was none to ask for). */
		boolean loaded;
		/** Next page of replies, or the first one again after it failed. */
		@Nullable
		Page next;

		CommentThread(@NonNull CommentClient.Comment comment) {
			top = new Entry(comment, false);
			replyCount = comment.replyCount();
			loaded = !comment.hasReplies();
		}

		boolean hasReplies() {
			return top.comment.hasReplies() || !replies.isEmpty();
		}

		/** Rows this thread takes: itself, then its replies and the more row when open. */
		int rowCount() {
			if (!expanded) return 1;
			return 1 + replies.size() + (loading || next != null ? 1 : 0);
		}
	}

	private static final int TYPE_COMMENT = 0;
	private static final int TYPE_REPLY = 1;
	private static final int TYPE_MORE = 2;
	/** Replies start here, under their comment's text (item_comment_more.xml matches). */
	private static final float REPLY_INDENT_DP = 44f;

	@NonNull
	private final Listener listener;
	@NonNull
	private final List<CommentThread> threads = new ArrayList<>();
	private boolean actions;
	/** The video's length, times past it aren't links. 0 if unknown. */
	private long durationMs;

	CommentAdapter(@NonNull Listener listener) {
		this.listener = listener;
	}

	void submit(@NonNull List<CommentClient.Comment> items) {
		threads.clear();
		for (CommentClient.Comment comment : items) threads.add(new CommentThread(comment));
		notifyDataSetChanged();
	}

	void addFirst(@NonNull CommentClient.Comment comment) {
		threads.add(0, new CommentThread(comment));
		notifyItemInserted(0);
	}

	void add(@NonNull List<CommentClient.Comment> items) {
		int start = getItemCount();
		for (CommentClient.Comment comment : items) threads.add(new CommentThread(comment));
		notifyItemRangeInserted(start, items.size());
	}

	/** Signed in with commenting on. Off closes the replies too, they're part of it. */
	void setActionsEnabled(boolean enabled) {
		if (actions == enabled) return;
		actions = enabled;
		if (!enabled) {
			for (CommentThread thread : threads) thread.expanded = false;
		}
		notifyDataSetChanged();
	}

	boolean actionsEnabled() {
		return actions;
	}

	/** The video's length came (or a new video): relink the times. */
	void setDurationMs(long durationMs) {
		if (this.durationMs == durationMs) return;
		this.durationMs = durationMs;
		notifyItemRangeChanged(0, getItemCount());
	}

	/**
	 * Redraws a thread whose rows changed (opened, closed, replies came).
	 * @param oldRows {@link CommentThread#rowCount()} before the change
	 */
	void threadChanged(@NonNull CommentThread thread, int oldRows) {
		int start = firstRow(thread);
		if (start < 0) return;
		int newRows = thread.rowCount();
		int common = Math.min(oldRows, newRows);
		notifyItemRangeChanged(start, common);
		if (newRows > oldRows) {
			notifyItemRangeInserted(start + oldRows, newRows - oldRows);
		} else if (newRows < oldRows) {
			notifyItemRangeRemoved(start + newRows, oldRows - newRows);
		}
	}

	void entryChanged(@NonNull Entry entry) {
		int row = 0;
		for (CommentThread thread : threads) {
			if (thread.top == entry) {
				notifyItemChanged(row);
				return;
			}
			if (thread.expanded) {
				int index = thread.replies.indexOf(entry);
				if (index >= 0) {
					notifyItemChanged(row + 1 + index);
					return;
				}
			}
			row += thread.rowCount();
		}
	}

	/** Adapter position of a thread's comment, -1 if it's gone. */
	int firstRow(@NonNull CommentThread thread) {
		int row = 0;
		for (CommentThread each : threads) {
			if (each == thread) return row;
			row += each.rowCount();
		}
		return -1;
	}

	@Override
	public int getItemCount() {
		int count = 0;
		for (CommentThread thread : threads) count += thread.rowCount();
		return count;
	}

	@Override
	public int getItemViewType(int position) {
		int row = position;
		for (CommentThread thread : threads) {
			int rows = thread.rowCount();
			if (row < rows) {
				if (row == 0) return TYPE_COMMENT;
				return row <= thread.replies.size() ? TYPE_REPLY : TYPE_MORE;
			}
			row -= rows;
		}
		throw new IndexOutOfBoundsException("No comment row " + position);
	}

	@NonNull
	@Override
	public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
		LayoutInflater inflater = LayoutInflater.from(parent.getContext());
		if (viewType == TYPE_MORE) {
			return new MoreHolder(inflater.inflate(R.layout.item_comment_more, parent, false));
		}
		return new CommentHolder(inflater.inflate(R.layout.item_comment, parent, false), viewType == TYPE_REPLY);
	}

	@Override
	public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
		int row = position;
		for (CommentThread thread : threads) {
			int rows = thread.rowCount();
			if (row < rows) {
				if (holder instanceof MoreHolder more) {
					more.bind(thread);
				} else if (holder instanceof CommentHolder comment) {
					comment.bind(thread, row == 0 ? thread.top : thread.replies.get(row - 1));
				}
				return;
			}
			row -= rows;
		}
	}

	private final class CommentHolder extends RecyclerView.ViewHolder {
		@NonNull
		private final TextView author;
		@NonNull
		private final TextView meta;
		@NonNull
		private final TextView text;
		@NonNull
		private final View actionsRow;
		@NonNull
		private final TextView like;
		@NonNull
		private final TextView reply;
		@NonNull
		private final TextView repliesToggle;
		private final boolean isReply;

		CommentHolder(@NonNull View itemView, boolean isReply) {
			super(itemView);
			this.isReply = isReply;
			author = itemView.findViewById(R.id.comment_author);
			meta = itemView.findViewById(R.id.comment_meta);
			text = itemView.findViewById(R.id.comment_text);
			actionsRow = itemView.findViewById(R.id.comment_actions);
			like = itemView.findViewById(R.id.comment_like);
			reply = itemView.findViewById(R.id.comment_reply);
			repliesToggle = itemView.findViewById(R.id.comment_replies);
			if (isReply) {
				// replies sit under their comment
				int indent = ViewUtils.dpToPx(itemView.getContext(), REPLY_INDENT_DP);
				itemView.setPaddingRelative(indent, itemView.getPaddingTop(), itemView.getPaddingEnd(),
								itemView.getPaddingBottom());
			}
		}

		void bind(@NonNull CommentThread thread, @NonNull Entry entry) {
			CommentClient.Comment comment = entry.comment;
			Context context = itemView.getContext();
			// username has its own view coloured by the theme (the accent). Some comments have no name
			// at all, and printing "null" there looked like shit.
			String name = comment.author();
			boolean hasAuthor = !name.isBlank();
			author.setText(hasAuthor ? name : "");
			author.setVisibility(hasAuthor ? View.VISIBLE : View.GONE);
			List<String> parts = new ArrayList<>(3);
			if (comment.published() != null && !comment.published().isBlank()) parts.add(comment.published());
			// with the like button showing, the count is on it
			boolean canLike = actions && entry.likeable();
			if (!canLike && entry.likes > 0) {
				parts.add(context.getResources().getQuantityString(R.plurals.watch_comment_likes, entry.likes, entry.likes));
			}
			if (comment.pinned()) parts.add(context.getString(R.string.watch_comment_pinned));
			String rest = String.join(StringUtils.META_SEPARATOR, parts);
			// separator after the name only if something follows
			meta.setText(hasAuthor && !rest.isEmpty() ? StringUtils.META_SEPARATOR + rest : rest);
			text.setText(CommentTimestamps.link(comment.text(), durationMs, listener::onSeek));

			boolean canReply = actions && comment.replyParams() != null;
			boolean showReplies = actions && !isReply && thread.hasReplies();
			actionsRow.setVisibility(canLike || canReply || showReplies ? View.VISIBLE : View.GONE);

			like.setVisibility(canLike ? View.VISIBLE : View.GONE);
			if (canLike) {
				like.setText(entry.likes > 0 ? StringUtils.compactCount(entry.likes) : "");
				like.setSelected(entry.liked);
				like.setEnabled(!entry.liking);
				like.setCompoundDrawablesRelativeWithIntrinsicBounds(
								entry.liked ? R.drawable.ic_thumb_up_filled : R.drawable.ic_thumb_up, 0, 0, 0);
				int tint = ViewUtils.themeColor(context, entry.liked
								? androidx.appcompat.R.attr.colorPrimary
								: com.google.android.material.R.attr.colorOnSurfaceVariant);
				TextViewCompat.setCompoundDrawableTintList(like, ColorStateList.valueOf(tint));
				like.setOnClickListener(v -> listener.onLike(entry));
			} else {
				like.setOnClickListener(null);
			}

			reply.setVisibility(canReply ? View.VISIBLE : View.GONE);
			reply.setOnClickListener(canReply ? v -> listener.onReply(thread, entry) : null);

			repliesToggle.setVisibility(showReplies ? View.VISIBLE : View.GONE);
			if (showReplies) {
				if (thread.expanded) {
					repliesToggle.setText(R.string.comment_hide_replies);
				} else if (thread.replyCount > 0) {
					repliesToggle.setText(context.getResources().getQuantityString(R.plurals.comment_replies,
									thread.replyCount, thread.replyCount));
				} else {
					repliesToggle.setText(R.string.comment_show_replies);
				}
				// tapping the comment opens them too; the text is selectable, so it needs its own listener
				View.OnClickListener toggle = v -> listener.onToggleReplies(thread);
				repliesToggle.setOnClickListener(toggle);
				itemView.setOnClickListener(toggle);
				// a link (time or web address) does its own thing instead
				text.setOnClickListener(v -> {
					if (!onLink(text)) toggle.onClick(v);
				});
			} else {
				repliesToggle.setOnClickListener(null);
				itemView.setOnClickListener(null);
				itemView.setClickable(false);
				text.setOnClickListener(null);
			}
		}
	}

	/** The tap that just ended was on a link: selectable text puts the cursor where it landed. */
	private static boolean onLink(@NonNull TextView view) {
		CharSequence shown = view.getText();
		int start = view.getSelectionStart();
		if (!(shown instanceof Spanned) || start < 0) return false;
		return ((Spanned) shown).getSpans(start, view.getSelectionEnd(), ClickableSpan.class).length > 0;
	}

	private final class MoreHolder extends RecyclerView.ViewHolder {
		@NonNull
		private final TextView label;

		MoreHolder(@NonNull View itemView) {
			super(itemView);
			label = itemView.findViewById(R.id.comment_more);
		}

		void bind(@NonNull CommentThread thread) {
			label.setText(thread.loading ? R.string.comment_loading_replies : R.string.comment_more_replies);
			label.setEnabled(!thread.loading);
			label.setOnClickListener(v -> listener.onMoreReplies(thread));
		}
	}
}
