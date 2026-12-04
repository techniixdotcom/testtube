package com.testtube.app.extractor;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Titles and channel names as creators wrote them. Search, channel pages and suggestions come
 * translated (by the creator or auto), so originals get looked up once per video and kept. What
 * channel feeds and the player give is already original and just remembered. Requests are video ids.
 */
public final class Originals extends LookupCache<Originals.Original> {
	/** Title and channel name as the creator wrote them. */
	public record Original(@NonNull String title, @Nullable String author) {
	}

	private static final class Holder {
		static final Originals INSTANCE = new Originals();
	}

	private Originals() {
		// creators rename stuff now and then; no answer (embedding off, removed) is kept, the listed
		// names stay
		super("Originals", "originals", 6000, TimeUnit.DAYS.toMillis(14), 300, true);
	}

	@NonNull
	public static Originals get() {
		return Holder.INSTANCE;
	}

	/** Originals of a video, or null if not known (yet). */
	@Nullable
	public Original find(@Nullable String videoId) {
		return findFor(videoId);
	}

	/** Row with original title and channel when known, as listed otherwise. */
	@NonNull
	public FeedItem apply(@NonNull FeedItem item) {
		Original original = find(item.videoId());
		if (original == null) return item;
		String author = original.author() != null ? original.author() : item.author();
		if (original.title().equals(item.title()) && Objects.equals(author, item.author())) return item;
		return item.withNames(original.title(), author);
	}

	/** For things known to be original (channel feed, player). */
	public void remember(@Nullable String videoId, @Nullable String title, @Nullable String author) {
		if (title != null) rememberFor(videoId, new Original(title, author));
	}

	@NonNull
	@Override
	String keyOf(@NonNull String videoId) {
		return videoId;
	}

	@Nullable
	@Override
	Original clean(@Nullable Original original) {
		if (original == null || original.title().isBlank()) return null;
		String author = original.author();
		return author != null && author.isBlank() ? new Original(original.title(), null) : original;
	}

	/** One line each, titles and names can't contain line breaks. */
	@NonNull
	@Override
	String encode(@NonNull Original original) {
		return original.title() + (original.author() != null ? "\n" + original.author() : "");
	}

	@NonNull
	@Override
	Original decode(@NonNull String stored) {
		int split = stored.indexOf('\n');
		return split < 0 ? new Original(stored, null)
						: new Original(stored.substring(0, split), stored.substring(split + 1));
	}
}
