package com.testtube.app.sites;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

record SpotifyItem(@NonNull SpotifyLink.Type type, @NonNull String name, @NonNull List<Track> tracks) {
	record Track(@NonNull String title, @Nullable String artist, long durationMs) {
		@NonNull
		String query() {
			return artist == null || artist.isBlank() ? title : artist + " - " + title;
		}
	}
}
