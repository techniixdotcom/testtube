package com.testtube.app.extractor.youtube;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.xml.sax.SAXException;

import java.io.StringReader;
import java.time.OffsetDateTime;

public class ChannelRssTest {
	@Test
	public void readsVideosAndShorts() throws Exception {
		ChannelRss.Feed feed = ChannelRss.parse(Fixtures.reader("channel_feed.xml"), "Old name");
		assertEquals("Kernel Channel", feed.author());
		// broken date and missing id are left out
		assertEquals(2, feed.entries().size());

		ChannelRss.Entry video = feed.entries().get(0);
		assertEquals("aaaaaaaaaaa", video.videoId());
		assertEquals("Compilers & you", video.title());
		assertEquals("Kernel Channel", video.author());
		assertEquals(4321L, video.views());
		assertEquals(OffsetDateTime.parse("2026-12-01T15:00:05+00:00").toInstant().toEpochMilli(), video.publishedMs());
		assertFalse(video.shortForm());

		ChannelRss.Entry shortVideo = feed.entries().get(1);
		assertTrue(shortVideo.shortForm());
		// no author in the entry: the feed's
		assertEquals("Kernel Channel", shortVideo.author());
		assertEquals(-1L, shortVideo.views());
	}

	@Test
	public void keepsTheKnownNameWhenTheFeedHasNone() throws Exception {
		ChannelRss.Feed feed = ChannelRss.parse(new StringReader(
						"<feed><entry><yt:videoId>x</yt:videoId><title>t</title>"
										+ "<published>2026-01-01T00:00:00Z</published></entry></feed>"), "Known name");
		assertEquals("Known name", feed.author());
		assertEquals("Known name", feed.entries().get(0).author());
	}

	@Test
	public void refusesDocumentTypes() {
		// no outside files or entity tricks in a feed
		assertThrows(SAXException.class, () -> ChannelRss.parse(new StringReader(
						"<?xml version=\"1.0\"?><!DOCTYPE feed [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
										+ "<feed><title>&x;</title></feed>"), "n"));
	}
}
