package com.testtube.app.extractor.youtube;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import java.io.IOException;
import java.io.Reader;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;

/** A channel's RSS feed (youtube.com/feeds/videos.xml): its newest videos without an account. */
public final class ChannelRss {
	private ChannelRss() {
	}

	/** @param views -1 if not given */
	public record Entry(@NonNull String videoId, @NonNull String title, @NonNull String author, long views,
	                    long publishedMs, boolean shortForm) {
	}

	/** @param author the channel's name as the feed gives it */
	public record Feed(@NonNull String author, @NonNull List<Entry> entries) {
	}

	/**
	 * Entries without an id, title or readable date are left out.
	 * @param fallbackAuthor channel name to use if the feed doesn't name it
	 */
	@NonNull
	public static Feed parse(@NonNull Reader xml, @NonNull String fallbackAuthor)
					throws IOException, SAXException, ParserConfigurationException {
		SAXParserFactory factory = SAXParserFactory.newInstance();
		// no DTDs or outside files: a feed never needs them
		disable(factory, "http://apache.org/xml/features/disallow-doctype-decl", true);
		disable(factory, "http://xml.org/sax/features/external-general-entities", false);
		disable(factory, "http://xml.org/sax/features/external-parameter-entities", false);
		SAXParser parser = factory.newSAXParser();
		Handler handler = new Handler(fallbackAuthor);
		parser.parse(new InputSource(xml), handler);
		return new Feed(handler.feedAuthor, handler.entries);
	}

	/** Sets a safety feature where the parser knows it (Android's knows fewer than the JDK's). */
	private static void disable(@NonNull SAXParserFactory factory, @NonNull String feature, boolean value) {
		try {
			factory.setFeature(feature, value);
		} catch (ParserConfigurationException | SAXException e) {
			// not supported here; this parser doesn't do it anyway
		}
	}

	private static final class Handler extends DefaultHandler {
		@NonNull
		final List<Entry> entries = new ArrayList<>();
		@NonNull
		String feedAuthor;
		private final StringBuilder text = new StringBuilder();
		private boolean inEntry;
		private boolean inAuthor;
		private boolean shortForm;
		private long views;
		@Nullable
		private String id;
		@Nullable
		private String title;
		@Nullable
		private String author;
		@Nullable
		private String published;

		Handler(@NonNull String fallbackAuthor) {
			feedAuthor = fallbackAuthor;
		}

		@Override
		public void startElement(String uri, String localName, String name, Attributes attributes) {
			text.setLength(0);
			switch (name) {
				case "entry" -> {
					inEntry = true;
					id = title = author = published = null;
					views = -1;
					shortForm = false;
				}
				case "author" -> inAuthor = true;
				// Shorts link to /shorts/ not /watch
				case "link" -> {
					String href = attributes.getValue("href");
					if (inEntry && href != null && href.contains("/shorts/")) shortForm = true;
				}
				case "media:statistics" -> {
					if (inEntry) views = number(attributes.getValue("views"));
				}
				default -> {
				}
			}
		}

		@Override
		public void characters(char[] chars, int start, int length) {
			text.append(chars, start, length);
		}

		@Override
		public void endElement(String uri, String localName, String name) {
			String value = text.toString();
			switch (name) {
				case "name" -> {
					if (!inAuthor) break;
					if (inEntry) author = value;
					else feedAuthor = value;
				}
				case "author" -> inAuthor = false;
				case "yt:videoId" -> {
					if (inEntry) id = value;
				}
				case "title" -> {
					if (inEntry) title = value;
				}
				case "published" -> {
					if (inEntry) published = value;
				}
				case "entry" -> {
					inEntry = false;
					add();
				}
				default -> {
				}
			}
			text.setLength(0);
		}

		private void add() {
			if (id == null || title == null || published == null) return;
			try {
				long time = OffsetDateTime.parse(published.trim()).toInstant().toEpochMilli();
				entries.add(new Entry(id.trim(), title, author != null ? author : feedAuthor, views, time, shortForm));
			} catch (RuntimeException ignored) {
				// skip unparseable dates
			}
		}

		private static long number(@Nullable String value) {
			if (value == null) return -1;
			try {
				return Long.parseLong(value.trim());
			} catch (NumberFormatException e) {
				return -1;
			}
		}
	}
}
