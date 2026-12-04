package com.testtube.app.extractor;

import android.text.Html;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonWriter;
import com.testtube.app.extractor.youtube.CommentResponses;

import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.comments.CommentsExtractor;
import org.schabi.newpipe.extractor.comments.CommentsInfoItem;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeCommentsExtractor;
import org.schabi.newpipe.extractor.stream.Description;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** A video's comments and replies, and liking, replying and posting as the signed-in account. */
public final class CommentClient {
	/**
	 * @param replyCount   0 when there are none, -1 if YouTube didn't say
	 * @param replies      first page of replies, null if there are none
	 * @param likeParams   like as the signed-in account, null if YouTube doesn't offer it
	 * @param unlikeParams take that like back
	 * @param replyParams  reply as the signed-in account
	 * @param liked        the signed-in account likes it
	 */
	public record Comment(@NonNull String author, @Nullable String avatarUrl, @NonNull String text,
	                      @Nullable String published, int likes, boolean pinned, int replyCount,
	                      @Nullable Page replies, @Nullable String likeParams,
	                      @Nullable String unlikeParams, @Nullable String replyParams, boolean liked) {
		/** One we just posted: no likes, replies or actions yet. */
		@NonNull
		public static Comment posted(@NonNull String author, @NonNull String text, @Nullable String published) {
			return new Comment(author, null, text, published, 0, false, 0, null, null, null, null, false);
		}

		public boolean hasReplies() {
			return replies != null && replyCount != 0;
		}
	}

	/**
	 * @param next         next page token, null at the end
	 * @param disabled     comments are off
	 * @param createParams token for posting, first page only and only if the account may comment
	 */
	public record CommentPage(@NonNull List<Comment> items, @Nullable Page next, boolean disabled,
	                          @Nullable String createParams) {
	}

	@NonNull
	private final AccountTasks tasks;

	public CommentClient(@NonNull DownloaderImpl downloader, @NonNull NativeAuth auth, @NonNull Executor executor) {
		tasks = new AccountTasks(downloader, auth, executor);
	}

	public boolean isSignedIn() {
		return tasks.isSignedIn();
	}

	/** A page of top-level comments, or of replies when {@code page} came from {@link Comment#replies()}. */
	@NonNull
	public CompletableFuture<CommentPage> comments(@NonNull String videoId, @Nullable Page page) {
		return tasks.submit(false, () -> loadComments(videoId, page));
	}

	@NonNull
	private static CommentPage loadComments(@NonNull String videoId, @Nullable Page page)
					throws IOException, ExtractionException {
		CommentsExtractor extractor = ServiceList.YouTube.getCommentsExtractor(FeedClient.watchUrl(videoId));
		ListExtractor.InfoItemsPage<CommentsInfoItem> result;
		String createParams = null;
		if (page == null) {
			extractor.fetchPage();
			if (extractor.isCommentsDisabled()) return new CommentPage(new ArrayList<>(), null, true, null);
			result = extractor.getInitialPage();
			if (extractor instanceof YoutubeCommentsExtractor youtube) {
				createParams = youtube.getCreateCommentParams();
			}
		} else {
			result = extractor.getPage(page);
		}
		List<Comment> out = new ArrayList<>();
		for (CommentsInfoItem item : result.getItems()) {
			Description text = item.getCommentText();
			String content = text == null ? "" : text.content();
			if (text != null && text.type() == Description.Type.HTML) {
				content = Html.fromHtml(content, Html.FROM_HTML_MODE_COMPACT).toString().trim();
			}
			if (content.isBlank()) continue;
			out.add(new Comment(item.getUploaderName() == null ? "" : item.getUploaderName(),
							FeedClient.image(item.getUploaderAvatars()), content, item.getTextualUploadDate(),
							item.getLikeCount(), item.isPinned(), item.getReplyCount(), item.getReplies(),
							item.getLikeActionParams(), item.getUnlikeActionParams(), item.getReplyParams(),
							item.isLiked()));
		}
		return new CommentPage(out, result.hasNextPage() ? result.getNextPage() : null, false, createParams);
	}

	/**
	 * Posts a top-level comment as the signed-in account.
	 * @param createParams from {@link CommentPage#createParams()}
	 * @return the comment as YouTube shows it, with the account name if the answer had it
	 */
	@NonNull
	public CompletableFuture<Comment> postComment(@NonNull String createParams, @NonNull String text) {
		return tasks.submit(true, () -> postText("comment/create_comment", "createCommentParams", createParams,
						"createCommentAction", text));
	}

	/**
	 * Likes a comment or takes the like back, as the signed-in account.
	 * @param action {@link Comment#likeParams()} or {@link Comment#unlikeParams()}
	 */
	@NonNull
	public CompletableFuture<Void> commentAction(@NonNull String action) {
		return tasks.submit(true, () -> {
			performCommentAction(action);
			return null;
		});
	}

	/**
	 * Replies to a comment as the signed-in account.
	 * @param replyParams {@link Comment#replyParams()}
	 */
	@NonNull
	public CompletableFuture<Comment> postReply(@NonNull String replyParams, @NonNull String text) {
		return tasks.submit(true, () -> postText("comment/create_comment_reply", "createReplyParams", replyParams,
						"createCommentReplyAction", text));
	}

	private static void performCommentAction(@NonNull String action) throws IOException, ExtractionException {
		Localization localization = NewPipe.getPreferredLocalization();
		ContentCountry country = NewPipe.getPreferredContentCountry();
		byte[] body = JsonWriter.string(YoutubeParsingHelper.prepareDesktopJsonBuilder(localization, country)
										.array("actions").value(action).end()
										.done())
						.getBytes(StandardCharsets.UTF_8);
		JsonObject response = YoutubeParsingHelper.getJsonPostResponse("comment/perform_comment_action", body,
						localization);
		throwIfRefused(response);
		if (CommentResponses.actionFailed(response)) throw new IOException("YouTube did not apply the comment action");
	}

	/** Posts a comment or reply and returns it as YouTube confirmed it. */
	@NonNull
	private static Comment postText(@NonNull String endpoint, @NonNull String paramsKey, @NonNull String params,
	                                @NonNull String actionKey, @NonNull String text)
					throws IOException, ExtractionException {
		Localization localization = NewPipe.getPreferredLocalization();
		ContentCountry country = NewPipe.getPreferredContentCountry();
		byte[] body = JsonWriter.string(YoutubeParsingHelper.prepareDesktopJsonBuilder(localization, country)
										.value("commentText", text)
										.value(paramsKey, params)
										.done())
						.getBytes(StandardCharsets.UTF_8);
		JsonObject response = YoutubeParsingHelper.getJsonPostResponse(endpoint, body, localization);
		throwIfRefused(response);
		CommentResponses.Posted posted = CommentResponses.posted(response, actionKey);
		if (!posted.confirmed()) throw new IOException("YouTube did not confirm the post (status " + posted.status() + ")");
		return Comment.posted(posted.author(), text, null);
	}

	private static void throwIfRefused(@NonNull JsonObject response) throws IOException {
		String refusal = CommentResponses.refusal(response);
		if (refusal != null) throw new IOException("YouTube refused the request: " + refusal);
	}
}
