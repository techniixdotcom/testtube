package com.testtube.app.ui;

import android.app.Activity;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.testtube.app.R;
import com.testtube.app.alerts.CommentAlerts;
import com.testtube.app.extractor.youtube.NotificationResponses.Item;
import com.testtube.app.util.ImageUtils;

import java.util.List;
import java.util.function.Consumer;

final class CommentAlertsSheet {
	private static final String LIKE = "LIKE";

	private CommentAlertsSheet() {
	}

	static void show(@NonNull Activity activity, @NonNull CommentAlerts alerts, @NonNull Consumer<Item> open) {
		if (!Dialogs.canShow(activity)) return;
		BottomSheetDialog dialog = new BottomSheetDialog(activity);
		View sheet = activity.getLayoutInflater().inflate(R.layout.bottom_sheet_alerts, new FrameLayout(activity),
						false);
		dialog.setContentView(sheet);
		View loading = sheet.findViewById(R.id.alerts_loading);
		TextView message = sheet.findViewById(R.id.alerts_message);
		RecyclerView list = sheet.findViewById(R.id.alerts_list);
		list.setLayoutManager(new LinearLayoutManager(activity));
		sheet.findViewById(R.id.alerts_close).setOnClickListener(v -> dialog.dismiss());
		dialog.show();
		alerts.open((items, error) -> {
			if (!dialog.isShowing()) return;
			loading.setVisibility(View.GONE);
			if (items == null || items.isEmpty()) {
				message.setText(items == null ? R.string.comment_alerts_failed : R.string.comment_alerts_empty);
				message.setVisibility(View.VISIBLE);
				return;
			}
			list.setAdapter(new Rows(items, item -> {
				dialog.dismiss();
				open.accept(item);
			}));
		});
	}

	@NonNull
	private static CharSequence titled(@NonNull Item item) {
		if (item.title() == null) return item.text();
		SpannableString styled = new SpannableString(item.title() + "\n" + item.text());
		styled.setSpan(new StyleSpan(Typeface.BOLD), 0, item.title().length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
		return styled;
	}

	private static final class Rows extends RecyclerView.Adapter<Row> {
		@NonNull
		private final List<Item> items;
		@NonNull
		private final Consumer<Item> open;

		Rows(@NonNull List<Item> items, @NonNull Consumer<Item> open) {
			this.items = items;
			this.open = open;
		}

		@NonNull
		@Override
		public Row onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
			return new Row(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_alert, parent, false));
		}

		@Override
		public void onBindViewHolder(@NonNull Row row, int position) {
			Item item = items.get(position);
			row.text.setText(titled(item));
			row.time.setText(item.time());
			row.time.setVisibility(item.time() == null ? View.GONE : View.VISIBLE);
			row.heading.setText(item.heading());
			row.heading.setVisibility(item.heading() == null ? View.GONE : View.VISIBLE);
			row.unread.setVisibility(item.read() ? View.INVISIBLE : View.VISIBLE);
			ImageUtils.load(row.avatar, item.avatarUrl(), R.drawable.bg_avatar_placeholder);
			boolean symbol = item.avatarUrl() == null && item.icon() != null;
			row.icon.setVisibility(symbol ? View.VISIBLE : View.GONE);
			if (symbol) row.icon.setImageResource(LIKE.equals(item.icon()) ? R.drawable.ic_thumb_up : R.drawable.ic_bell);
			row.thumbnailFrame.setVisibility(item.thumbnailUrl() == null ? View.GONE : View.VISIBLE);
			if (item.thumbnailUrl() != null) ImageUtils.loadThumb(row.thumbnail, item.thumbnailUrl());
			boolean opens = item.videoId() != null || item.link() != null;
			row.row.setEnabled(opens);
			row.row.setOnClickListener(opens ? v -> open.accept(item) : null);
		}

		@Override
		public void onViewRecycled(@NonNull Row row) {
			ImageUtils.clear(row.avatar);
			ImageUtils.clear(row.thumbnail);
		}

		@Override
		public int getItemCount() {
			return items.size();
		}
	}

	private static final class Row extends RecyclerView.ViewHolder {
		final TextView heading;
		final View row;
		final ImageView avatar;
		final ImageView icon;
		final ImageView thumbnail;
		final View thumbnailFrame;
		final TextView text;
		final TextView time;
		final View unread;

		Row(@NonNull View view) {
			super(view);
			heading = view.findViewById(R.id.alert_heading);
			row = view.findViewById(R.id.alert_row);
			avatar = view.findViewById(R.id.alert_avatar);
			icon = view.findViewById(R.id.alert_icon);
			thumbnail = view.findViewById(R.id.alert_thumbnail);
			thumbnailFrame = view.findViewById(R.id.alert_thumbnail_frame);
			text = view.findViewById(R.id.alert_text);
			time = view.findViewById(R.id.alert_time);
			unread = view.findViewById(R.id.alert_unread);
		}
	}
}
