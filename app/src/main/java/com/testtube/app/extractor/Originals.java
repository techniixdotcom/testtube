package com.testtube.app.extractor;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

public final class Originals extends LookupCache<Originals.Original> {
	public record Original(@NonNull String title, @Nullable String author) {
	}

	private static final class Holder {
		static final Originals INSTANCE = new Originals();
	}

	private Originals() {
		super("Originals", "originals", 6000, TimeUnit.DAYS.toMillis(14), 300, true);
	}

	@NonNull
	public static Originals get() {
		return Holder.INSTANCE;
	}

	@Nullable
	public Original find(@Nullable String videoId) {
		return findFor(videoId);
	}

	@NonNull
	public FeedItem apply(@NonNull FeedItem item) {
		Original original = find(item.videoId());
		if (original == null) return item;
		String author = original.author() != null ? original.author() : item.author();
		if (original.title().equals(item.title()) && Objects.equals(author, item.author())) return item;
		return item.withNames(original.title(), author);
	}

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
