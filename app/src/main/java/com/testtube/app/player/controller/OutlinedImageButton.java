package com.testtube.app.player.controller;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageButton;

/**
 * Player button whose icon has a fine black outline, so white icons stay visible over a white
 * video. Every icon it's given (play/pause, loop modes, lock) gets one.
 */
public final class OutlinedImageButton extends AppCompatImageButton {
	private static final float OUTLINE_DP = 0.5f;

	public OutlinedImageButton(@NonNull Context context) {
		super(context);
	}

	public OutlinedImageButton(@NonNull Context context, @Nullable AttributeSet attrs) {
		super(context, attrs);
	}

	public OutlinedImageButton(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
		super(context, attrs, defStyleAttr);
	}

	@Override
	public void setImageDrawable(@Nullable Drawable drawable) {
		// also called from the superclass constructor, so nothing here may rely on fields
		if (drawable != null && !(drawable instanceof Outlined)) {
			// fractions of a pixel stay (drawn smoothed), but never under one pixel
			float width = Math.max(1f, OUTLINE_DP * getResources().getDisplayMetrics().density);
			drawable = new Outlined(drawable, width);
		}
		super.setImageDrawable(drawable);
	}

	/**
	 * The icon drawn over a black copy of itself nudged one outline width in eight directions; the
	 * diagonal ones as far out as the straight ones, so corners aren't thicker.
	 */
	private static final class Outlined extends Drawable implements Drawable.Callback {
		private static final float DIAGONAL = (float) Math.sqrt(0.5);
		private static final float[][] DIRECTIONS = {
				{-DIAGONAL, -DIAGONAL}, {0, -1}, {DIAGONAL, -DIAGONAL}, {-1, 0}, {1, 0},
				{-DIAGONAL, DIAGONAL}, {0, 1}, {DIAGONAL, DIAGONAL}};
		@NonNull
		private final Drawable icon;
		/** Null when the icon can't be copied; then it's drawn without an outline. */
		@Nullable
		private final Drawable outline;
		private final float width;

		Outlined(@NonNull Drawable source, float width) {
			this.width = width;
			Drawable.ConstantState state = source.getConstantState();
			icon = source.mutate();
			outline = state != null ? state.newDrawable().mutate() : null;
			if (outline != null) outline.setColorFilter(new PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN));
			icon.setCallback(this);
		}

		@Override
		public void draw(@NonNull Canvas canvas) {
			if (outline != null) {
				for (float[] direction : DIRECTIONS) {
					int save = canvas.save();
					canvas.translate(direction[0] * width, direction[1] * width);
					outline.draw(canvas);
					canvas.restoreToCount(save);
				}
			}
			icon.draw(canvas);
		}

		@Override
		protected void onBoundsChange(@NonNull Rect bounds) {
			icon.setBounds(bounds);
			if (outline != null) outline.setBounds(bounds);
		}

		@Override
		public int getIntrinsicWidth() {
			return icon.getIntrinsicWidth();
		}

		@Override
		public int getIntrinsicHeight() {
			return icon.getIntrinsicHeight();
		}

		@Override
		public void setAlpha(int alpha) {
			icon.setAlpha(alpha);
			if (outline != null) outline.setAlpha(alpha);
		}

		/** Tints and filters color the icon; the outline stays black. */
		@Override
		public void setColorFilter(@Nullable ColorFilter colorFilter) {
			icon.setColorFilter(colorFilter);
		}

		@Override
		public void setTintList(@Nullable ColorStateList tint) {
			icon.setTintList(tint);
		}

		@Override
		public void setTintMode(@Nullable PorterDuff.Mode tintMode) {
			icon.setTintMode(tintMode);
		}

		@Override
		public int getOpacity() {
			return PixelFormat.TRANSLUCENT;
		}

		@Override
		public boolean isStateful() {
			return icon.isStateful();
		}

		@Override
		protected boolean onStateChange(@NonNull int[] state) {
			if (outline != null) outline.setState(state);
			return icon.setState(state);
		}

		@Override
		protected boolean onLevelChange(int level) {
			if (outline != null) outline.setLevel(level);
			return icon.setLevel(level);
		}

		@Override
		public boolean setVisible(boolean visible, boolean restart) {
			if (outline != null) outline.setVisible(visible, restart);
			icon.setVisible(visible, restart);
			return super.setVisible(visible, restart);
		}

		@Override
		public void invalidateDrawable(@NonNull Drawable who) {
			invalidateSelf();
		}

		@Override
		public void scheduleDrawable(@NonNull Drawable who, @NonNull Runnable what, long when) {
			scheduleSelf(what, when);
		}

		@Override
		public void unscheduleDrawable(@NonNull Drawable who, @NonNull Runnable what) {
			unscheduleSelf(what);
		}
	}
}
