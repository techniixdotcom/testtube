package com.testtube.app.debug;

import android.app.Activity;
import android.content.ClipData;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import com.testtube.app.R;
import com.testtube.app.ui.Dialogs;
import com.testtube.app.util.DeviceUtils;
import com.testtube.app.util.ToastUtils;

import java.io.File;

final class DebugLogDialog {
	private static final int SHOWN_LINES = 300;
	private static final int COPIED_LINES = 1500;
	private static final long REFRESH_MS = 500L;
	private static final int PADDING_DP = 12;
	private static final String EVENTS_HEADER = "\n==== Events ====\n";

	private DebugLogDialog() {
	}

	static void show(@NonNull Activity activity) {
		int padding = Math.round(PADDING_DP * activity.getResources().getDisplayMetrics().density);
		TextView text = new TextView(activity);
		text.setTypeface(Typeface.MONOSPACE);
		text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
		text.setPadding(padding, padding, padding, padding);
		ScrollView scroll = new ScrollView(activity);
		scroll.addView(text);
		Handler handler = new Handler(Looper.getMainLooper());
		Runnable refresh = new Runnable() {
			private long shown = -1L;

			@Override
			public void run() {
				long version = DebugLog.version();
				if (version != shown) {
					shown = version;
					String notices = DebugLog.notices();
					text.setText(notices.isEmpty() ? DebugLog.tail(SHOWN_LINES)
									: DebugLog.tail(SHOWN_LINES) + EVENTS_HEADER + notices);
					scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
				}
				handler.postDelayed(this, REFRESH_MS);
			}
		};
		AlertDialog dialog = Dialogs.builder(activity)
						.setTitle(R.string.setting_debug_log)
						.setView(scroll)
						.setPositiveButton(R.string.copy, null)
						.setNeutralButton(R.string.clear, null)
						.setNegativeButton(R.string.share, null)
						.setOnDismissListener(closed -> handler.removeCallbacks(refresh))
						.create();
		dialog.setOnShowListener(opened -> {
			dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
				DeviceUtils.copyToClipboard(activity, activity.getString(R.string.setting_debug_log),
								DebugLog.tail(COPIED_LINES) + EVENTS_HEADER + DebugLog.notices());
				DebugLog.acknowledge();
				ToastUtils.show(activity, R.string.debug_info_copied);
			});
			dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v -> DebugLog.clear());
			dialog.getButton(DialogInterface.BUTTON_NEGATIVE).setOnClickListener(v -> share(activity));
			handler.post(refresh);
		});
		dialog.show();
	}

	private static void share(@NonNull Activity activity) {
		File file = DebugLog.file();
		if (file == null) return;
		Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".provider", file);
		Intent send = new Intent(Intent.ACTION_SEND)
						.setType("text/plain")
						.putExtra(Intent.EXTRA_STREAM, uri)
						.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
		send.setClipData(ClipData.newRawUri(file.getName(), uri));
		activity.startActivity(Intent.createChooser(send, activity.getString(R.string.share)));
		DebugLog.acknowledge();
	}
}
