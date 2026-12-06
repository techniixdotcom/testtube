package com.testtube.app.extractor.youtube;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.testtube.app.Constant;

import org.junit.Test;

public class WatchPageTest {
	@Test
	public void fullWatchPage() throws Exception {
		WatchPage.Summary page = WatchPage.parse(Fixtures.json("watch_next.json"));
		assertNotNull(page);
		assertEquals("How kernels compile", page.title());
		assertEquals(1_234_567L, page.views());
		assertFalse(page.live());
		assertEquals("3 days ago", page.published());
		assertEquals("Kernel Channel", page.channelName());
		assertEquals(Constant.HOME_URL + "/@kernelchannel", page.channelUrl());
		assertEquals("https://yt3.ggpht.com/a=s176", page.avatarUrl());
	}

	@Test
	public void liveWithoutHandleOrAvatar() throws Exception {
		WatchPage.Summary page = WatchPage.parse(Fixtures.json("watch_next_minimal.json"));
		assertNotNull(page);
		assertTrue(page.live());
		assertEquals(512L, page.views());
		assertEquals("Started streaming 5 minutes ago", page.published());
		assertEquals(Constant.HOME_URL + "/channel/UCzyxwvutsrqponmlkjihgfe", page.channelUrl());
		assertNull(page.avatarUrl());
	}

	@Test
	public void removedVideoHasNoSummary() throws Exception {
		assertNull(WatchPage.parse(Fixtures.json("watch_removed.json")));
	}

	@Test
	public void autoplayFromTheSetFirst() throws Exception {
		assertEquals("nextVideo01", WatchPage.autoplayId(Fixtures.json("watch_autoplay_set.json")));
	}

	@Test
	public void autoplayFromThePlayerOverlay() throws Exception {
		assertEquals("overlayVid02", WatchPage.autoplayId(Fixtures.json("watch_autoplay_overlay.json")));
	}

	@Test
	public void noAutoplayNamed() throws Exception {
		assertNull(WatchPage.autoplayId(Fixtures.json("watch_next.json")));
	}
}
