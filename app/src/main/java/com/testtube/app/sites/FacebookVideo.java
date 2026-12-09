package com.testtube.app.sites;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

record FacebookVideo(@NonNull String streamUrl,
                     @Nullable String title,
                     @Nullable String author,
                     @Nullable String thumbnailUrl,
                     @Nullable String description,
                     long durationMs) {
}
