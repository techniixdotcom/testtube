package com.testtube.app.external;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.testtube.app.extractor.VideoDetails;

public record ExternalVideo(@NonNull String id,
                            @NonNull String pageUrl,
                            @NonNull String streamUrl,
                            boolean hls,
                            @Nullable String title,
                            @Nullable String author,
                            @Nullable String thumbnailUrl,
                            @Nullable String description,
                            long durationMs,
                            @NonNull String userAgent,
                            @Nullable byte[] artwork) {
	@NonNull
	public VideoDetails toDetails() {
		return new VideoDetails(id, title, author, description, durationMs > 0L ? durationMs / 1000L : 0L,
						thumbnailUrl, 0L, null, null, null, -1L);
	}
}
