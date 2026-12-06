package com.testtube.app.extractor.youtube;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class TvNextTest {
	private static final String PLAYING = "currentVid1";

	@Test
	public void firstSuggestionShelfOnly() throws Exception {
		TvNext.Page page = TvNext.suggestions(Fixtures.json("tv_next.json"), PLAYING);
		assertEquals(List.of("tvVideo0001", "tvLive00002", "tvVideo0007"), ids(page));
		assertEquals("tvMoreToken1", page.continuation());
	}

	@Test
	public void videoTileDetails() throws Exception {
		TvNext.Tile tile = TvNext.suggestions(Fixtures.json("tv_next.json"), PLAYING).tiles().get(0);
		assertEquals("Full album live", tile.title());
		assertEquals("Music Channel", tile.author());
		assertEquals("UC7eAfUjR9gdIjoaoQaS0W-A", tile.channelId());
		assertEquals(4 * 3600 + 36 * 60 + 2, tile.durationSeconds());
		assertEquals("81K views", tile.viewsText());
		assertEquals("4 months ago", tile.published());
		assertFalse(tile.live());
	}

	@Test
	public void liveTileHasNoDurationOrViews() throws Exception {
		TvNext.Tile tile = TvNext.suggestions(Fixtures.json("tv_next.json"), PLAYING).tiles().get(1);
		assertTrue(tile.live());
		assertEquals(-1, tile.durationSeconds());
		assertNull(tile.viewsText());
		assertNull(tile.published());
		assertNull(tile.channelId());
	}

	@Test
	public void authorWithoutChannelLink() throws Exception {
		TvNext.Tile tile = TvNext.suggestions(Fixtures.json("tv_next.json"), PLAYING).tiles().get(2);
		assertEquals("Plain Author", tile.author());
		assertNull(tile.channelId());
		assertEquals(12 * 60 + 5, tile.durationSeconds());
		assertEquals("98K views", tile.viewsText());
		assertNull(tile.published());
	}

	@Test
	public void olderPivotShape() throws Exception {
		TvNext.Page page = TvNext.suggestions(Fixtures.json("tv_next_pivot.json"), PLAYING);
		assertEquals(List.of("tvRelated08"), ids(page));
		assertNull(page.continuation());
	}

	@Test
	public void noSuggestions() throws Exception {
		TvNext.Page page = TvNext.suggestions(Fixtures.json("tv_next_empty.json"), PLAYING);
		assertTrue(page.tiles().isEmpty());
		assertNull(page.continuation());
		assertNull(TvNext.autoplayId(Fixtures.json("tv_next_empty.json")));
	}

	@Test
	public void moreOfTheShelf() throws Exception {
		TvNext.Page page = TvNext.more(Fixtures.json("tv_next_more.json"), PLAYING);
		assertEquals(List.of("tvMore00009"), ids(page));
		assertEquals("1.2M views", page.tiles().get(0).viewsText());
		assertEquals("tvMoreToken2", page.continuation());
	}

	@Test
	public void endOfTheShelf() throws Exception {
		TvNext.Page page = TvNext.more(Fixtures.json("tv_next_more_end.json"), PLAYING);
		assertTrue(page.tiles().isEmpty());
		assertNull(page.continuation());
	}

	@Test
	public void autoplayFromTheSet() throws Exception {
		assertEquals("tvVideo0007", TvNext.autoplayId(Fixtures.json("tv_next.json")));
	}

	@Test
	public void durations() {
		assertEquals(65, TvNext.seconds("1:05"));
		assertEquals(3600, TvNext.seconds("1:00:00"));
		assertEquals(-1, TvNext.seconds("LIVE"));
		assertEquals(-1, TvNext.seconds("12"));
		assertEquals(-1, TvNext.seconds("1:2:3:4"));
		assertEquals(-1, TvNext.seconds("1::05"));
	}

	private static List<String> ids(TvNext.Page page) {
		List<String> ids = new ArrayList<>();
		for (TvNext.Tile tile : page.tiles()) ids.add(tile.videoId());
		return ids;
	}
}
