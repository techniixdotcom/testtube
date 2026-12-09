package com.testtube.app.extractor;

import androidx.annotation.Nullable;

public record AuthContext(
				@Nullable String cookies,
				@Nullable String visitorData,
				@Nullable String dataSyncId,
				@Nullable String clientVersion,
				@Nullable String sessionIndex,
				boolean loggedIn) {
}
