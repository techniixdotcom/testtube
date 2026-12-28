package com.testtube.app.extractor.youtube;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.grack.nanojson.JsonParser;

import org.junit.Test;

import java.util.List;

public class NotificationResponsesTest {
	private static List<NotificationResponses.Item> inbox() throws Exception {
		return NotificationResponses.inbox(Fixtures.json("notification_menu.json"));
	}

	@Test
	public void everythingIsListedInYoutubesOrder() throws Exception {
		List<NotificationResponses.Item> items = inbox();
		assertEquals(4, items.size());
		assertEquals("124", items.get(0).id());
		assertEquals("125", items.get(1).id());
		assertEquals("123", items.get(2).id());
		assertEquals("127", items.get(3).id());
	}

	@Test
	public void headingSitsOnTheFirstEntryOfEachSection() throws Exception {
		List<NotificationResponses.Item> items = inbox();
		assertEquals("Important", items.get(0).heading());
		assertEquals("More notifications", items.get(1).heading());
		assertNull(items.get(2).heading());
		assertNull(items.get(3).heading());
	}

	@Test
	public void uploadCarriesTitleTextPicturesTimeAndVideo() throws Exception {
		NotificationResponses.Item upload = inbox().get(0);
		assertEquals("Hack the Clown", upload.title());
		assertEquals("Uploaded: The Linux Backdoor", upload.text());
		assertEquals("2 hours ago", upload.time());
		assertEquals("https://yt3.ggpht.com/a=s88", upload.avatarUrl());
		assertEquals("https://i.ytimg.com/vi/zzzzzzzzzzz/mqdefault.jpg", upload.thumbnailUrl());
		assertEquals("zzzzzzzzzzz", upload.videoId());
		assertNull(upload.icon());
		assertFalse(upload.read());
	}

	@Test
	public void likesCarryAnIconInsteadOfAPicture() throws Exception {
		NotificationResponses.Item likes = inbox().get(1);
		assertEquals("You got 617 likes", likes.title());
		assertEquals("'mean while my knife can't even peel an orange'", likes.text());
		assertEquals("LIKE", likes.icon());
		assertNull(likes.avatarUrl());
		assertEquals("lllllllllll", likes.videoId());
	}

	@Test
	public void replyWithoutATitleAndWithANumericId() throws Exception {
		NotificationResponses.Item reply = inbox().get(2);
		assertNull(reply.title());
		assertEquals("Anna replied: \"hello\"", reply.text());
		assertEquals("abcdefghijk", reply.videoId());
		assertTrue(reply.read());
	}

	@Test
	public void entryWithoutAVideoKeepsItsLink() throws Exception {
		NotificationResponses.Item post = inbox().get(3);
		assertNull(post.videoId());
		assertEquals("/post/Ugkx123", post.link());
	}

	@Test
	public void olderEntriesFollowTheNewestWithoutRepeats() throws Exception {
		List<NotificationResponses.Item> older = NotificationResponses.inbox(JsonParser.object().from(
						"{\"continuationItems\":[{\"notificationRenderer\":{\"shortMessage\":{\"simpleText\":\"Anna\"},"
										+ "\"notificationId\":\"123\"}},{\"notificationRenderer\":{\"shortMessage\":"
										+ "{\"simpleText\":\"Oldest\"},\"notificationId\":\"9\"}}]}"));
		assertEquals(2, older.size());
		List<NotificationResponses.Item> merged = NotificationResponses.merge(inbox(), older);
		assertEquals(5, merged.size());
		assertEquals("124", merged.get(0).id());
		assertEquals("9", merged.get(4).id());
	}

	@Test
	public void unseenCountAtTheTopOrInsideAnAction() throws Exception {
		assertEquals(3, NotificationResponses.unseenCount(
						JsonParser.object().from("{\"responseContext\":{},\"unseenCount\":3}")));
		assertEquals(0, NotificationResponses.unseenCount(JsonParser.object().from(
						"{\"actions\":[{\"updateNotificationsUnseenCountAction\":{\"unseenCount\":0}}]}")));
	}

	@Test
	public void missingUnseenCountIsUnknown() throws Exception {
		assertEquals(-1, NotificationResponses.unseenCount(JsonParser.object().from("{\"responseContext\":{}}")));
	}
}
