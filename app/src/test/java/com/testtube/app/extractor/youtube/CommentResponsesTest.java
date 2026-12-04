package com.testtube.app.extractor.youtube;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CommentResponsesTest {
	@Test
	public void likeThatWorked() throws Exception {
		assertNull(CommentResponses.refusal(Fixtures.json("comment_action_ok.json")));
		assertFalse(CommentResponses.actionFailed(Fixtures.json("comment_action_ok.json")));
	}

	@Test
	public void likeThatFailed() throws Exception {
		assertTrue(CommentResponses.actionFailed(Fixtures.json("comment_action_failed.json")));
	}

	@Test
	public void refusedRequestGivesYoutubesReason() throws Exception {
		assertEquals("Request is missing required authentication credential.",
						CommentResponses.refusal(Fixtures.json("comment_refused.json")));
	}

	@Test
	public void commentConfirmedByEntityWithoutStatus() throws Exception {
		CommentResponses.Posted posted = CommentResponses.posted(Fixtures.json("comment_created_entity.json"),
						"createCommentAction");
		assertTrue(posted.confirmed());
		assertNull(posted.status());
		assertEquals("@mychannel", posted.author());
	}

	@Test
	public void replyConfirmedByStatusAuthorFromRenderer() throws Exception {
		CommentResponses.Posted posted = CommentResponses.posted(Fixtures.json("reply_created_renderer.json"),
						"createCommentReplyAction");
		assertTrue(posted.confirmed());
		assertEquals("STATUS_SUCCEEDED", posted.status());
		assertEquals("@mychannel", posted.author());
	}

	@Test
	public void unconfirmedPostIsNotTakenAsPosted() throws Exception {
		CommentResponses.Posted posted = CommentResponses.posted(Fixtures.json("comment_unconfirmed.json"),
						"createCommentAction");
		assertFalse(posted.confirmed());
		assertEquals("STATUS_FAILED", posted.status());
		assertEquals("", posted.author());
	}
}
