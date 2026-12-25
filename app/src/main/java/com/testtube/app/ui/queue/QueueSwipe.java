package com.testtube.app.ui.queue;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.testtube.app.R;
import com.testtube.app.extractor.FeedItem;
import com.testtube.app.util.ViewUtils;

public final class QueueSwipe extends ItemTouchHelper.SimpleCallback {
	public interface Target {
		@Nullable
		FeedItem itemFor(@NonNull RecyclerView.ViewHolder holder);

		void enqueue(@NonNull FeedItem item);

		void follow(@NonNull FeedItem item);

		default boolean canFollow() {
			return true;
		}
	}

	public interface Actions {
		boolean canAdd(@NonNull RecyclerView.ViewHolder holder);

		void add(@NonNull RecyclerView.ViewHolder holder);

		default boolean canFollow(@NonNull RecyclerView.ViewHolder holder) {
			return false;
		}

		default void follow(@NonNull RecyclerView.ViewHolder holder) {
		}
	}

	@NonNull
	private final Actions actions;
	@NonNull
	private final ColorDrawable background;
	@Nullable
	private final Drawable logo;
	@NonNull
	private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
	@NonNull
	private final String addLabel;
	@NonNull
	private final String followLabel;
	private final float density;

	public QueueSwipe(@NonNull Context context, @NonNull Target target) {
		this(context, new Actions() {
			@Override
			public boolean canAdd(@NonNull RecyclerView.ViewHolder holder) {
				return target.itemFor(holder) != null;
			}

			@Override
			public void add(@NonNull RecyclerView.ViewHolder holder) {
				FeedItem item = target.itemFor(holder);
				if (item != null) target.enqueue(item);
			}

			@Override
			public boolean canFollow(@NonNull RecyclerView.ViewHolder holder) {
				return target.canFollow() && target.itemFor(holder) != null;
			}

			@Override
			public void follow(@NonNull RecyclerView.ViewHolder holder) {
				FeedItem item = target.itemFor(holder);
				if (item != null) target.follow(item);
			}
		});
	}

	public QueueSwipe(@NonNull Context context, @NonNull Actions actions) {
		super(0, ItemTouchHelper.RIGHT | ItemTouchHelper.LEFT);
		this.actions = actions;
		this.density = context.getResources().getDisplayMetrics().density;
		background = new ColorDrawable(ViewUtils.themeColor(context, R.attr.ttSwipeBackground));
		int content = ViewUtils.themeColor(context, R.attr.ttSwipeContent);
		Drawable icon = ContextCompat.getDrawable(context, R.drawable.ic_testtube_logo);
		if (icon != null) {
			icon = icon.mutate();
			icon.setTint(content);
		}
		logo = icon;
		addLabel = context.getString(R.string.swipe_add);
		followLabel = context.getString(R.string.swipe_follow);
		labelPaint.setColor(content);
		labelPaint.setTextAlign(Paint.Align.CENTER);
		labelPaint.setTextSize(14 * density);
		labelPaint.setTypeface(ViewUtils.appTypeface(context, Typeface.BOLD));
	}

	@Override
	public int getSwipeDirs(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
		return (actions.canAdd(viewHolder) ? ItemTouchHelper.RIGHT : 0)
						| (actions.canFollow(viewHolder) ? ItemTouchHelper.LEFT : 0);
	}

	@Override
	public boolean onMove(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder,
	                      @NonNull RecyclerView.ViewHolder other) {
		return false;
	}

	@Override
	public float getSwipeThreshold(@NonNull RecyclerView.ViewHolder viewHolder) {
		return 0.35f;
	}

	@Override
	public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
		if (direction == ItemTouchHelper.RIGHT) actions.add(viewHolder);
		else actions.follow(viewHolder);
		RecyclerView.Adapter<?> adapter = viewHolder.getBindingAdapter();
		int position = viewHolder.getBindingAdapterPosition();
		if (adapter != null && position != RecyclerView.NO_POSITION) adapter.notifyItemChanged(position);
	}

	@Override
	public void onChildDraw(@NonNull Canvas canvas, @NonNull RecyclerView recyclerView,
	                        @NonNull RecyclerView.ViewHolder viewHolder, float dX, float dY,
	                        int actionState, boolean isCurrentlyActive) {
		if (dX != 0) {
			View row = viewHolder.itemView;
			boolean right = dX > 0;
			int width = (int) Math.abs(dX);
			int left = right ? row.getLeft() : row.getRight() - width;
			background.setBounds(left, row.getTop(), left + width, row.getBottom());
			background.draw(canvas);
			int logoSize = (int) (40 * density);
			int gap = (int) (6 * density);
			int block = logoSize + gap + (int) (16 * density);
			if (logo != null && width > block + 16 * density) {
				float centerX = right ? row.getLeft() + 56 * density : row.getRight() - 56 * density;
				int top = row.getTop() + (row.getHeight() - block) / 2;
				logo.setBounds((int) centerX - logoSize / 2, top, (int) centerX + logoSize / 2, top + logoSize);
				logo.draw(canvas);
				canvas.drawText(right ? addLabel : followLabel, centerX,
								top + logoSize + gap + 12 * density, labelPaint);
			}
		}
		super.onChildDraw(canvas, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive);
	}
}
