package com.testtube.app.extractor.youtube;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;

import org.junit.Test;

public class YtJsonTest {
	@Test
	public void text_readsEveryShape() throws Exception {
		assertEquals("plain", YtJson.text(JsonParser.object().from("{\"simpleText\":\"plain\"}")));
		assertEquals("a b", YtJson.text(JsonParser.object().from("{\"runs\":[{\"text\":\"a \"},{\"bold\":true},{\"text\":\"b\"}]}")));
		assertEquals("new", YtJson.text(JsonParser.object().from("{\"content\":\"new\"}")));
		assertNull(YtJson.text(new JsonObject()));
	}

	@Test
	public void count_readsLocalisedNumbers() {
		assertEquals(1_234_567L, YtJson.count("1,234,567 views"));
		assertEquals(1_234L, YtJson.count("1.234 vues"));
		assertEquals(-1L, YtJson.count("No views"));
		assertEquals(-1L, YtJson.count(null));
		assertEquals(-1L, YtJson.count("9999999999999999999"));
	}

	@Test
	public void find_searchesDepthFirstAndStopsAtFirst() throws Exception {
		JsonObject root = JsonParser.object().from(
						"{\"a\":[{\"b\":{\"target\":{\"n\":1}}},{\"target\":{\"n\":2}}],\"c\":{\"target\":\"not an object\"}}");
		assertEquals(1, YtJson.find(root, "target").getInt("n"));
		assertNull(YtJson.find(root, "missing"));
		JsonObject direct = root.getArray("a").getObject(1).getObject("target");
		assertSame(direct, YtJson.find(root.getArray("a").getObject(1), "target"));
	}

	@Test
	public void largestThumbnail_isTheLastUsableOne() throws Exception {
		assertEquals("big", YtJson.largestThumbnail(JsonParser.object().from(
						"{\"thumbnails\":[{\"url\":\"small\"},{\"url\":\"big\"},{\"url\":\" \"}]}")));
		assertNull(YtJson.largestThumbnail(new JsonObject()));
	}
}
