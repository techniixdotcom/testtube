package com.testtube.app.ui;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.widget.EditText;

import androidx.annotation.NonNull;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.testtube.app.AppGraph;
import com.testtube.app.R;
import com.testtube.app.filter.ContentFilters;
import com.testtube.app.filter.ListedChannel;
import com.testtube.app.util.ToastUtils;

import java.util.ArrayList;
import java.util.List;

/** Channels allowed past the AI filter: untick to remove, or add one by link or @handle. */
final class AiExceptionsDialog {
	private static final String CHANNEL_URL = "https://www.youtube.com/channel/";

	private AiExceptionsDialog() {
	}

	/** @param changed after the list changed, main thread */
	static void show(@NonNull Activity activity, @NonNull ContentFilters filters, @NonNull Runnable changed) {
		List<ListedChannel> channels = filters.aiAllowedChannels();
		MaterialAlertDialogBuilder builder = Dialogs.builder(activity)
						.setTitle(R.string.setting_ai_allowed)
						.setNeutralButton(R.string.ai_allowed_add, (dialog, which) -> askForChannel(activity, filters, changed));
		if (channels.isEmpty()) {
			builder.setMessage(R.string.ai_allowed_empty).setPositiveButton(android.R.string.ok, null);
		} else {
			String[] names = new String[channels.size()];
			boolean[] kept = new boolean[channels.size()];
			for (int i = 0; i < names.length; i++) {
				names[i] = channels.get(i).name();
				kept[i] = true;
			}
			builder.setMultiChoiceItems(names, kept, (dialog, which, checked) -> kept[which] = checked)
							.setPositiveButton(android.R.string.ok, (dialog, which) -> {
								List<ListedChannel> removed = new ArrayList<>();
								for (int i = 0; i < kept.length; i++) {
									if (!kept[i]) removed.add(channels.get(i));
								}
								if (removed.isEmpty()) return;
								filters.removeAiAllowed(removed);
								changed.run();
							})
							.setNegativeButton(R.string.cancel, null);
		}
		builder.show();
	}

	private static void askForChannel(@NonNull Activity activity, @NonNull ContentFilters filters,
	                                  @NonNull Runnable changed) {
		EditText input = new EditText(activity);
		input.setHint(R.string.subs_add_hint);
		input.setSingleLine(true);
		input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
		int padding = (int) (20 * activity.getResources().getDisplayMetrics().density);
		input.setPadding(padding, padding, padding, padding);
		Dialogs.builder(activity)
						.setTitle(R.string.ai_allowed_add)
						.setView(input)
						.setPositiveButton(android.R.string.ok, (dialog, which) -> {
							String text = input.getText().toString().trim();
							if (text.isEmpty()) {
								show(activity, filters, changed);
								return;
							}
							ToastUtils.show(activity, R.string.subs_looking_up);
							Handler main = new Handler(Looper.getMainLooper());
							AppGraph.of(activity).feedClient().resolveChannel(text).whenComplete((channel, error) -> main.post(() -> {
								if (activity.isFinishing() || activity.isDestroyed()) return;
								if (error != null || channel == null) {
									ToastUtils.show(activity, R.string.subs_add_failed);
								} else {
									String name = channel.name().isBlank() ? null : channel.name();
									// the handle typed in, too: lists link channels either way
									String handle = text.startsWith("@") ? "https://www.youtube.com/" + text : text;
									if (filters.allowPastAi(name, CHANNEL_URL + channel.id(), handle)) {
										changed.run();
										ToastUtils.show(activity, activity.getString(R.string.ai_allowed_done,
														name != null ? name : text));
									}
								}
								show(activity, filters, changed);
							}));
						})
						.setNegativeButton(R.string.cancel, (dialog, which) -> show(activity, filters, changed))
						.show();
	}
}
