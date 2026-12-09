package com.testtube.app.filter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public record ListedChannel(@NonNull String name, @Nullable String path, @Nullable String altPath) {
}
