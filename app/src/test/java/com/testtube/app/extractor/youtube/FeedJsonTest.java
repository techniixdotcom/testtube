package com.testtube.app.extractor.youtube;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.grack.nanojson.JsonParser;

import org.junit.Test;

public class FeedJsonTest {
	@Test
	public void continuationStraightInTheEndpoint() throws Exception {
		assertEquals("4qmFsgKbAx", FeedJson.continuation(
						Fixtures.json("continuation_direct.json").getObject("continuationItemRenderer")));
	}

	@Test
	public void continuationInsideACommandList() throws Exception {
		assertEquals("EqMDEgNjYXQ", FeedJson.continuation(
						Fixtures.json("continuation_command.json").getObject("continuationItemRenderer")));
	}

	@Test
	public void noContinuation() throws Exception {
		assertNull(FeedJson.continuation(JsonParser.object().from("{\"continuationEndpoint\":{}}")));
	}

	@Test
	public void skipsAdsPromosAndChrome() {
		assertTrue(FeedJson.skips("adSlotRenderer", true));
		assertTrue(FeedJson.skips("promotedSparklesWebRenderer", true));
		assertTrue(FeedJson.skips("inFeedAdLayoutRenderer", true));
		assertTrue(FeedJson.skips("primetimePromoRenderer", true));
		assertTrue(FeedJson.skips("searchPyvRenderer", true));
		assertTrue(FeedJson.skips("responseContext", true));
		assertFalse(FeedJson.skips("videoRenderer", true));
		assertFalse(FeedJson.skips("richItemRenderer", true));
		// "header" is a whole part; a name that merely contains it is not
		assertFalse(FeedJson.skips("headerRenderer", true));
		// a word starting with "ad" isn't an ad
		assertFalse(FeedJson.skips("additionalInfo", true));
	}

	@Test
	public void shortsOnlyWhenWanted() {
		assertTrue(FeedJson.skips("reelShelfRenderer", false));
		assertFalse(FeedJson.skips("reelShelfRenderer", true));
		assertFalse(FeedJson.skips("shortsLockupViewModel", true));
	}

	@Test
	public void lockupKinds() throws Exception {
		assertEquals(FeedJson.Lockup.VIDEO,
						FeedJson.lockup(JsonParser.object().from("{\"contentType\":\"LOCKUP_CONTENT_TYPE_VIDEO\"}")));
		assertEquals(FeedJson.Lockup.PLAYLIST,
						FeedJson.lockup(JsonParser.object().from("{\"contentType\":\"LOCKUP_CONTENT_TYPE_MIX\"}")));
		assertEquals(FeedJson.Lockup.PLAYLIST,
						FeedJson.lockup(JsonParser.object().from("{\"contentType\":\"LOCKUP_CONTENT_TYPE_PLAYLIST\"}")));
		assertEquals(FeedJson.Lockup.OTHER,
						FeedJson.lockup(JsonParser.object().from("{\"contentType\":\"LOCKUP_CONTENT_TYPE_PODCAST\"}")));
		assertEquals(FeedJson.Lockup.OTHER, FeedJson.lockup(JsonParser.object().from("{}")));
	}
}
