package com.testtube.app.filter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Channel on one of the user's lists (blocked, allowed past the AI filter), matched by name and,
 * when known, URL paths ("/@handle", "/channel/UC...").
 */
public record ListedChannel(@NonNull String name, @Nullable String path, @Nullable String altPath) {
}
