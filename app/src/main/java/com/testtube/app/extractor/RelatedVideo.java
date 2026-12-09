package com.testtube.app.extractor;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public record RelatedVideo(@NonNull String id,
                           @Nullable String uploaderName,
                           @Nullable String uploaderUrl,
                           @Nullable String title,
                           long durationSeconds,
                           long viewCount,
                           @Nullable String published,
                           @Nullable String uploaderAvatarUrl) {
}
