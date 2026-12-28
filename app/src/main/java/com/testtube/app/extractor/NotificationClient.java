package com.testtube.app.extractor;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.grack.nanojson.JsonBuilder;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonWriter;
import com.testtube.app.extractor.youtube.CommentResponses;
import com.testtube.app.extractor.youtube.NotificationResponses;

import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

public final class NotificationClient {
	private static final String TAG = "CommentAlerts";
	private static final String INBOX_MENU = "NOTIFICATIONS_MENU_REQUEST_TYPE_INBOX";
	private static final String INBOX_PAGE = "FEnotifications_inbox";

	@NonNull
	private final AccountTasks tasks;

	public NotificationClient(@NonNull DownloaderImpl downloader, @NonNull NativeAuth auth,
	                          @NonNull Executor executor) {
		tasks = new AccountTasks(downloader, auth, executor);
	}

	public boolean isSignedIn() {
		return tasks.isSignedIn();
	}

	@NonNull
	public CompletableFuture<Integer> unseenCount() {
		return tasks.submit(true, () -> NotificationResponses.unseenCount(
						post("notification/get_unseen_count", null, null)));
	}

	@NonNull
	public CompletableFuture<List<NotificationResponses.Item>> inbox() {
		return tasks.submit(true, () -> {
			List<NotificationResponses.Item> page = read(() -> post("browse", "browseId", INBOX_PAGE));
			List<NotificationResponses.Item> menu = read(() -> post("notification/get_notification_menu",
							"notificationsMenuRequestType", INBOX_MENU));
			if (page == null && menu == null) throw new IOException("YouTube sent no notification list");
			Log.d(TAG, "notifications: page " + (page == null ? "failed" : page.size()) + ", menu "
							+ (menu == null ? "failed" : menu.size()));
			if (page == null) return menu;
			return menu == null ? page : NotificationResponses.merge(page, menu);
		});
	}

	private interface Source {
		@NonNull
		JsonObject load() throws IOException, ExtractionException;
	}

	@Nullable
	private static List<NotificationResponses.Item> read(@NonNull Source source) {
		try {
			return NotificationResponses.inbox(source.load());
		} catch (IOException | ExtractionException | RuntimeException e) {
			Log.w(TAG, "a notification list could not be loaded: " + e);
			return null;
		}
	}

	@NonNull
	private static JsonObject post(@NonNull String endpoint, @Nullable String key, @Nullable String value)
					throws IOException, ExtractionException {
		Localization localization = NewPipe.getPreferredLocalization();
		JsonBuilder<JsonObject> request = YoutubeParsingHelper.prepareDesktopJsonBuilder(localization,
						NewPipe.getPreferredContentCountry());
		if (key != null) request.value(key, value);
		byte[] body = JsonWriter.string(request.done()).getBytes(StandardCharsets.UTF_8);
		JsonObject response = YoutubeParsingHelper.getJsonPostResponse(endpoint, body, localization);
		String refusal = CommentResponses.refusal(response);
		if (refusal != null) throw new IOException("YouTube refused the request: " + refusal);
		return response;
	}
}
