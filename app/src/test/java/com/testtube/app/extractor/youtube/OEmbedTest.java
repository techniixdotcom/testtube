package com.testtube.app.extractor.youtube;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.grack.nanojson.JsonParserException;

import org.junit.Test;

public class OEmbedTest {
	@Test
	public void titleAndChannelAsWritten() throws Exception {
		assertEquals(new OEmbed.Names("Original Title, not translated", "Créateur Original"),
						OEmbed.parse(Fixtures.text("oembed.json")));
	}

	@Test
	public void blankAuthorBecomesNull() throws Exception {
		assertEquals(new OEmbed.Names("Only a title", null), OEmbed.parse(Fixtures.text("oembed_no_author.json")));
	}

	@Test
	public void noTitleNoAnswer() throws Exception {
		assertNull(OEmbed.parse("{\"title\":\"\"}"));
	}

	@Test(expected = JsonParserException.class)
	public void notJsonIsAnError() throws Exception {
		OEmbed.parse("Not Found");
	}
}
